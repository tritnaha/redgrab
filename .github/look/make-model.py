#!/usr/bin/env python3
"""Makes the two files the app's picture check fetches (app/src/main/java/app/redgrab/look/LookModel.kt).

    make-model.py <open_clip_model.safetensors> <folder>

  look-picture-1.onnx   a picture  -> 512 numbers    in: "image", float [n, 3, 224, 224]    out: "image_embeddings"
  look-words-1.onnx     a sentence -> 512 numbers    in: "text", int64 [n, length], each row from the start mark
                                                     to the end mark, no padding            out: "text_embeddings"

Both are the halves of one public model, OpenCLIP ViT-B/16 trained by LAION on LAION-2B (MIT licence), with its weights kept
in 8 bits instead of 32: nothing is trained or left out here. SOURCE says where the weights come from; a file with another
checksum is refused. The same weights give the same bytes on any computer: what is worked out is rounding, number by number,
and nothing is random, dated or dependent on the processor. The checksums of both files are in files.sha256 beside this.

A changed file gets a new number (look-picture-2.onnx, in a release of its own): the app knows each file by its checksum,
and app/src/main/assets/look/heads.* only fits the picture file it was made with.
"""
import hashlib
import json
import struct
import sys
from pathlib import Path

import numpy as np
from onnx import OperatorSetIdProto, TensorProto, checker, helper, numpy_helper

SOURCE = "https://huggingface.co/laion/CLIP-ViT-B-16-laion2B-s34B-b88K/resolve/7288da5a0d6f0b51c4a2b27c624837a9236d0112/open_clip_model.safetensors"
SHA256 = "3f25d29d3cc74e1d25d47e0593b4dd0864ced1e9b4d8e486a247ca4502f227f1"
LAYERS, MOST, END = 12, 77, 2**63 - 1
FLOAT, INT64 = TensorProto.FLOAT, TensorProto.INT64


def read(path):
    """The weights by name. A .safetensors file is a list of names and places, and then the numbers."""
    data = Path(path).read_bytes()
    if hashlib.sha256(data).hexdigest() != SHA256:
        sys.exit(f"{path} is not the file from {SOURCE}")
    start = 8 + struct.unpack("<Q", data[:8])[0]
    names = json.loads(data[8:start])
    names.pop("__metadata__", None)
    if {v["dtype"] for v in names.values()} != {"F32"}:
        sys.exit("Not all of it is in 32 bits")
    return {k: np.frombuffer(data, "<f4", offset=start + v["data_offsets"][0], count=int(np.prod(v["shape"]))).reshape(v["shape"]) for k, v in names.items()}


def eight_bits(a):
    """Each row of [a] in 8 bits: value = (number - zero) * scale, with the row's lowest and highest value (and 0) at the ends.

    To the last bit what ONNX Runtime 1.23.2 does in quantizeAndTranspose (onnxruntime/core/mlas/lib/q4_dq.cpp)."""
    low, high = np.minimum(a.min(-1, keepdims=True), 0), np.maximum(a.max(-1, keepdims=True), 0)
    scale = (high - low) / np.float32(255)
    there = np.where(scale == 0, np.float32(1), scale)  # a row of nothing but zeros

    def rounded(x):  # halves away from zero, as C's roundf; numpy's own rounding takes them to the even number
        whole = np.trunc(x)
        return np.clip(whole + (x - whole >= 0.5), 0, 255).astype("u1")

    zero = rounded(-low / there)
    return rounded(a * np.where(scale == 0, np.float32(0), 1 / there) + zero.astype("f4")), scale, zero


class Graph:
    """Puts a model together. A step is called place/Kind, place/Kind_1 ..., and what comes out of it the same with "_output_0": PyTorch's way."""

    def __init__(self):
        self.nodes, self.weights, self.late, self.count = [], [], [], {}

    def op(self, place, kind, *inputs, out=None, **how):
        k = self.count[place, kind] = self.count.get((place, kind), -1) + 1
        name = f"{place}/{kind}" + (f"_{k}" if k else "")
        self.nodes.append(helper.make_node(kind, inputs, [out or f"{name}_output_0"], name, **how))
        return out or f"{name}_output_0"

    def number(self, place, v, kind=INT64):
        """A fixed number, or a list of them."""
        return self.op(place, "Constant", value=numpy_helper.from_array(np.array(v, helper.tensor_dtype_to_np_dtype(kind))))

    def weight(self, name, a):
        self.weights.append(numpy_helper.from_array(np.ascontiguousarray(a), name))
        return name

    def times(self, place, x, name, a):
        """x times the matrix [a] (rows in, columns out), which is kept in 8 bits: 32 numbers of a column at a time share a scale.

        Level 4: what comes in is brought to 8 bits as well, for the processor's own instructions for that."""
        rows, columns = a.shape
        q, scale, zero = eight_bits(a.T.reshape(columns, rows // 32, 32))
        k = self.count[place, "MatMul"] = self.count.get((place, "MatMul"), -1) + 1
        step = f"{place}/MatMul" + (f"_{k}" if k else "")
        self.late += [numpy_helper.from_array(b, f"{name}_{what}") for what, b in (("Q8", q), ("scales", scale.reshape(-1)), ("zero_points", zero.reshape(-1)))]
        self.nodes.append(helper.make_node("MatMulNBits", [x] + [t.name for t in self.late[-3:]], [f"{step}_output_0"], f"{step}_Q8", domain="com.microsoft",
                                           K=rows, N=columns, accuracy_level=4, bits=8, block_size=32))
        return f"{step}_output_0"

    def save(self, path, name, given, wanted, **more):
        # A step comes as soon as what it needs is there; what needs nothing comes first, and what only needs weights after that.
        # Any such order would do. This is the one the runtime's own tool leaves, in the file the app's numbers were made with.
        users, missing, order = {}, [sum(map(bool, n.input)) for n in self.nodes], []
        for i, n in enumerate(self.nodes):
            for x in filter(None, n.input):
                users.setdefault(x, []).append(i)

        def there(x):
            for i in users.get(x, ()):
                missing[i] -= 1
                if not missing[i]:
                    order.append(i)

        order += [i for i, m in enumerate(missing) if not m]
        for x in sorted([w.name for w in self.weights + self.late] + [given.name]):
            there(x)
        for i in order:  # grows while it is gone through
            for x in self.nodes[i].output:
                there(x)
        graph = helper.make_graph([self.nodes[i] for i in order], name, [given], [wanted], self.weights + self.late)
        model = helper.make_model(graph, ir_version=8, opset_imports=[OperatorSetIdProto(version=18), helper.make_opsetid("com.microsoft", 1)], **more)
        checker.check_model(model)
        path.write_bytes(model.SerializeToString(deterministic=True))


def picture(w, path):
    """The picture half, step by step and name by name as PyTorch 2.5.1 wrote it down when it was first turned into an ONNX file.

    Much of it only asks for sizes that are known. It stays that way so that the file is, byte for byte, the one that
    app/src/main/assets/look/heads.* was made with, and nothing has to be measured again."""
    g, top = Graph(), "/visual"

    def loose(b):
        """The exporter numbered the zeros it added itself through the whole file: by step, and by result."""
        g.nodes.append(helper.make_node("Constant", [], [f"onnx::Unsqueeze_{b}"], f"Constant_{len(g.nodes) + 664}", value=numpy_helper.from_array(np.array([0]))))
        return f"onnx::Unsqueeze_{b}"

    def norm(place, x):
        name = place.strip("/").replace("/", ".")
        return g.op(place, "Cast", g.op(place, "LayerNormalization", x, f"{name}.weight", f"{name}.bias", axis=-1, epsilon=1e-5), to=FLOAT)

    names = ["conv1.weight", "ln_pre.weight", "ln_pre.bias"]
    for i in range(LAYERS):
        names += [f"transformer.resblocks.{i}.{n}" for n in ("ln_1.weight", "ln_1.bias", "attn.in_proj_bias", "attn.out_proj.weight", "attn.out_proj.bias",
                                                            "ln_2.weight", "ln_2.bias", "mlp.c_fc.bias", "mlp.c_proj.bias")]
    for n in names + ["ln_post.weight", "ln_post.bias"]:
        g.weight(f"visual.{n}", w[f"visual.{n}"])
    g.weight("onnx::Expand_2340", w["visual.class_embedding"].reshape(1, 1, 768))
    g.weight("onnx::Add_2343", w["visual.positional_embedding"])

    # 14 by 14 squares of 16 by 16 pixels, a mark in front of them that will stand for the whole, and where each one is.
    one = g.number(f"{top}/conv1", 1)
    x = g.op(f"{top}/conv1", "Conv", "image", "visual.conv1.weight", dilations=[1, 1], group=1, kernel_shape=[16, 16], pads=[0, 0, 0, 0], strides=[16, 16])
    nought = g.number(top, 0)
    sizes = [g.op(top, "Gather", g.op(top, "Shape", x), g.number(top, i), axis=0) for i in (0, 1)]
    sizes = [g.op(top, "Unsqueeze", s, loose(b)) for s, b in zip(sizes, (163, 165))]
    x = g.op(top, "Transpose", g.op(top, "Reshape", x, g.op(top, "Concat", *sizes, g.number(top, [-1]), axis=0), allowzero=0), perm=[0, 2, 1])
    n = g.op(top, "Unsqueeze", g.op(top, "Gather", g.op(top, "Shape", x), g.number(top, 0), axis=0), g.number(top, [0]))
    n = g.op(top, "Reshape", g.op(top, "Concat", n, g.number(top, [-1]), g.number(top, [-1]), axis=0), g.number(top, [-1]), allowzero=0)
    ones = g.op(top, "ConstantOfShape", g.op(top, "Shape", n), value=numpy_helper.from_array(np.array([1])))
    n = g.op(top, "Where", g.op(top, "Equal", n, g.op(top, "Mul", ones, g.number(top, -1))), ones, n)
    mark = g.op(top, "Cast", g.op(top, "Expand", "onnx::Expand_2340", n), to=FLOAT)
    x = norm(f"{top}/ln_pre", g.op(top, "Add", g.op(top, "Concat", mark, x, axis=1), "onnx::Add_2343"))

    two = None
    for i in range(LAYERS):
        block, name = f"{top}/transformer/resblocks.{i}", f"visual.transformer.resblocks.{i}"
        at, gelu = f"{block}/attn", f"{block}/mlp/gelu"
        # What the exporter's own zeros were called: the first layer counts one step less on the way ("two" was there already in the others).
        zeros = iter([177 * i + b + (i > 0 and b < 290) for b in (229, 260, 262, 264, 272, 274, 282, 284, 293, 297, 299, 303, 307, 309, 312, 316, 318, 342, 344, 352, 354, 356)])
        op = lambda kind, *a, **how: g.op(at, kind, *a, **how)
        num = lambda v, kind=INT64: g.number(at, v, kind)
        size = lambda t, axis: op("Gather", op("Shape", t), num(axis), axis=0)
        dim = lambda t: op("Unsqueeze", t, loose(next(zeros)))

        y = op("Transpose", norm(f"{block}/ln_1", x), perm=[1, 0, 2])
        long, batch = size(y, 0), size(y, 1)
        two = two or num(2)
        wide = size(y, 2)
        head = op("Cast", op("Cast", op("Div", wide, num(12)), to=INT64), to=INT64)
        s, a, b, c = op("Shape", y), num([0]), num([-1]), num([END])
        each = op("Squeeze", op("Slice", s, b, c, a), num([0]))
        # What each square asks for, offers and holds: one matrix, taken apart in three.
        y = op("Add", f"{name}.attn.in_proj_bias", g.times(at, y, f"onnx::MatMul_{2344 + 10 * i}", w[f"{name}.attn.in_proj_weight"].T))
        three = op("Concat", num([3]), dim(each), axis=0)
        last = op("Mod", num([2]), num([3]))
        s, a = op("Shape", y), num([0])
        before = op("Slice", s, a, op("Reshape", last, num([1])))
        after = op("Slice", s, op("Reshape", op("Add", last, num([1])), num([1])), num([END]))
        y = op("Unsqueeze", op("Reshape", y, op("Concat", before, three, after, axis=0), allowzero=0), num([0]))
        y = op("Squeeze", op("Transpose", y, perm=[3, 1, 2, 0, 4]), num([3]))
        q, k, v = [op("Gather", y, j, axis=0) for j in (nought, one, two)]
        # Twelve heads side by side.
        heads = op("Mul", batch, num(12))
        q = op("Transpose", op("Reshape", q, op("Concat", dim(long), dim(heads), dim(head), axis=0), allowzero=0), perm=[1, 0, 2])
        k, v = [op("Transpose", op("Reshape", t, op("Concat", num([197]), dim(heads), dim(head), axis=0), allowzero=0), perm=[1, 0, 2]) for t in (k, v)]
        far = size(k, 1)
        q = op("Reshape", q, op("Concat", dim(batch), num([12]), dim(long), dim(head), axis=0), allowzero=0)
        shapes = [op("Concat", dim(batch), num([12]), dim(far), dim(head), axis=0) for _ in "kv"]
        k, v = [op("Reshape", t, s, allowzero=0) for t, s in zip((k, v), shapes)]
        root = op("Sqrt", op("Cast", op("Slice", op("Shape", q), num([-1]), num([END])), to=FLOAT))
        root = op("Cast", op("Div", num([1], FLOAT), root), to=FLOAT)
        k = op("Transpose", k, perm=[0, 1, 3, 2])
        q = op("Mul", q, op("Sqrt", root))
        k = op("Mul", k, op("Sqrt", root))
        g.count[at, "MatMul"] = 0  # the first one is in g.times
        y = op("Transpose", op("MatMul", op("Softmax", op("MatMul", q, k), axis=-1), v), perm=[2, 0, 1, 3])
        y = op("Reshape", y, op("Concat", dim(op("Mul", batch, long)), dim(wide), axis=0), allowzero=0)
        y = op("Gemm", y, f"{name}.attn.out_proj.weight", f"{name}.attn.out_proj.bias", alpha=1.0, beta=1.0, transB=1)
        wide = size(y, 1)
        y = op("Transpose", op("Reshape", y, op("Concat", dim(long), dim(batch), dim(wide), axis=0), allowzero=0), perm=[1, 0, 2])
        x = g.op(block, "Add", x, y)
        # And what each square makes of that by itself.
        y = g.times(f"{block}/mlp/c_fc", norm(f"{block}/ln_2", x), f"onnx::MatMul_{2352 + 10 * i}", w[f"{name}.mlp.c_fc.weight"].T)
        y = g.op(f"{block}/mlp/c_fc", "Add", f"{name}.mlp.c_fc.bias", y)
        z = g.op(gelu, "Erf", g.op(gelu, "Div", y, g.number(gelu, 2**0.5, FLOAT)))
        z = g.op(gelu, "Mul", y, g.op(gelu, "Add", z, g.number(gelu, 1, FLOAT)))
        y = g.times(f"{block}/mlp/c_proj", g.op(gelu, "Mul", z, g.number(gelu, 0.5, FLOAT)), f"onnx::MatMul_{2353 + 10 * i}", w[f"{name}.mlp.c_proj.weight"].T)
        x = g.op(block, "Add", x, g.op(f"{block}/mlp/c_proj", "Add", f"{name}.mlp.c_proj.bias", y))

    # The mark in front, as 512 numbers of length 1.
    x = g.times(top, g.op(top, "Gather", norm(f"{top}/ln_post", x), nought, axis=1), "visual.proj", w["visual.proj"])
    length = g.op("", "ReduceL2", x, g.number("", [-1]), keepdims=1)
    length = g.op("", "Clip", length, g.number("", 1e-12, FLOAT), "")
    g.op("", "Div", x, g.op("", "Expand", length, g.op("", "Shape", x)), out="image_embeddings")
    g.save(path, "main_graph", helper.make_tensor_value_info("image", FLOAT, ["batch_size", 3, 224, 224]),
           helper.make_tensor_value_info("image_embeddings", FLOAT, ["batch_size", "Divimage_embeddings_dim_1"]), producer_name="pytorch", producer_version="2.5.1")


def words(w, path):
    """The words half, written as short as it goes: there is no earlier file to match."""
    g = Graph()
    op, num = (lambda kind, *a, **how: g.op("", kind, *a, **how)), (lambda v: g.number("", v))

    def norm(name, x):
        return op("LayerNormalization", x, g.weight(f"{name}.weight", w[f"{name}.weight"]), g.weight(f"{name}.bias", w[f"{name}.bias"]), axis=-1, epsilon=1e-5)

    def matrix(x, name):
        return op("Add", g.times("", x, f"{name}weight", w[f"{name}weight"].T), g.weight(f"{name}bias", w[f"{name}bias"]))

    # The list of word pieces is the largest part of it by far. In 8 bits too, with a scale for each piece.
    q, scale, zero = [op("Gather", g.weight(f"pieces.{n}", a), "text", axis=0) for n, a in zip(("numbers", "scale", "zero"), eight_bits(w["token_embedding.weight"]))]
    x = op("Mul", op("Sub", op("Cast", q, to=FLOAT), op("Cast", zero, to=FLOAT)), scale)
    long = op("Slice", op("Shape", "text"), num([1]), num([2]))
    x = op("Add", x, op("Slice", g.weight("positions", w["positional_embedding"]), num([0]), long, num([0])))
    # A piece sees itself and those before it. So the end mark is the only one that has seen the sentence, and what would follow it makes no difference.
    ahead = op("Slice", g.weight("ahead", np.triu(np.full((MOST, MOST), -1e9, "f4"), 1)), num([0, 0]), op("Concat", long, long, axis=0), num([0, 1]))
    for i in range(LAYERS):
        name = f"transformer.resblocks.{i}"
        y = op("Reshape", matrix(norm(f"{name}.ln_1", x), f"{name}.attn.in_proj_"), num([0, 0, 3, 8, 64]))
        q, k, v = [op("Transpose", op("Gather", y, num(j), axis=2), perm=p) for j, p in enumerate(([0, 2, 1, 3], [0, 2, 3, 1], [0, 2, 1, 3]))]
        y = op("Div", op("MatMul", q, k), g.number("", 8, FLOAT))
        y = op("MatMul", op("Softmax", op("Add", y, ahead), axis=-1), v)
        y = op("Reshape", op("Transpose", y, perm=[0, 2, 1, 3]), num([0, 0, 512]))
        x = op("Add", x, matrix(y, f"{name}.attn.out_proj."))
        y = matrix(norm(f"{name}.ln_2", x), f"{name}.mlp.c_fc.")
        z = op("Add", op("Erf", op("Div", y, g.number("", 2**0.5, FLOAT))), g.number("", 1, FLOAT))
        x = op("Add", x, matrix(op("Mul", op("Mul", y, z), g.number("", 0.5, FLOAT)), f"{name}.mlp.c_proj."))
    x = g.times("", norm("ln_final", op("Gather", x, num(-1), axis=1)), "text_projection", w["text_projection"])
    op("Div", x, op("ReduceL2", x, num([-1]), keepdims=1), out="text_embeddings")
    g.save(path, "words", helper.make_tensor_value_info("text", INT64, ["n", "length"]), helper.make_tensor_value_info("text_embeddings", FLOAT, ["n", 512]),
           doc_string="The words half of OpenCLIP ViT-B/16 (LAION-2B, MIT licence), weights in 8 bits")


if __name__ == "__main__":
    if len(sys.argv) != 3:
        sys.exit(__doc__)
    w, folder = read(sys.argv[1]), Path(sys.argv[2])
    folder.mkdir(parents=True, exist_ok=True)
    picture(w, folder / "look-picture-1.onnx")
    words(w, folder / "look-words-1.onnx")
    for f in sorted(folder.glob("look-*.onnx")):
        print(hashlib.sha256(f.read_bytes()).hexdigest(), "", f.name, f.stat().st_size, "bytes")
