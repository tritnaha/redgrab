#!/usr/bin/env python3
"""Makes the two files the app's picture check fetches (app/src/main/java/app/redgrab/look/LookModel.kt).

    make-model.py <open_clip_model.safetensors> <folder>

  look-picture-2.onnx   a picture  -> 512 numbers    in: "image", float [n, 3, 224, 224]    out: "image_embeddings"
  look-words-1.onnx     a sentence -> 512 numbers    in: "text", int64 [n, length], each row from the start mark
                                                     to the end mark, no padding            out: "text_embeddings"

Both are the halves of one public model, OpenCLIP ViT-B/16 trained by LAION on LAION-2B (MIT licence), with its weights kept
in 8 bits instead of 32: nothing is trained or left out here. SOURCE says where the weights come from; a file with another
checksum is refused. The same weights give the same bytes on any computer: what is worked out is rounding, number by number,
and nothing is random, dated or dependent on the processor. The checksums of both files are in files.sha256 beside this.

A changed file gets a new number (look-picture-3.onnx, in a release of its own): the app knows each file by its checksum,
and app/src/main/assets/look/heads.* only fits the picture file it was made with.

look-picture-1.onnx held the same weights with a scale for every 32 numbers. The second one is for speed: ARM processors have
instructions for whole matrices of 8-bit numbers (i8mm), and the runtime uses them only for a matrix with one scale to a
column and numbers that come in with one scale for all. Half the time for a look, measured on ARM (.github/look-speed).
Two things keep it nearly as exact, see Graph.quick and evened: on 230 previews its numbers were .9992 like those in 32 bits, the
first file's .9999. A picture of one strong colour is the worst case (.92 to .98).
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
LAYERS, MOST = 12, 77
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

    def quick(self, x, name, a, bias):
        """x times the matrix [a] (rows in, columns out) plus [bias], with one scale to a column, in the step phones have instructions for.

        What comes in gets one scale as well, worked out anew for each picture. A few squares have numbers many times larger than
        all others and would leave the rest nothing of it: so each square is divided by its own largest number first, and
        multiplied by it afterwards."""
        scale = np.abs(a).max(0) / np.float32(127)
        q = np.clip(np.rint(a / np.where(scale == 0, np.float32(1), scale)), -127, 127).astype("i1")
        most = self.op(name, "Max", self.op(name, "ReduceMax", self.op(name, "Abs", x), self.number(name, [-1]), keepdims=1), self.number(name, 1e-6, FLOAT))
        given = [self.op(name, "Div", x, most), self.weight(f"{name}.q", q), self.weight(f"{name}.scale", scale), self.weight(f"{name}.zero", np.zeros(len(scale), "i1"))]
        self.nodes.append(helper.make_node("DynamicQuantizeMatMul", given, [f"{name}/times"], f"{name}/DynamicQuantizeMatMul", domain="com.microsoft"))
        return self.op(name, "Add", self.op(name, "Mul", f"{name}/times", most), self.weight(f"{name}.bias", bias))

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


def evened(w):
    """The weights with the numbers inside the model brought to one size, from channel to channel, so that one scale does for all.

    Where a matrix takes numbers in, each channel is divided by a factor and the matrix's row for it multiplied by the same: what
    comes out is what it was. The division costs nothing where there is a step before it that can do it as well (the norm, or the
    matrix that made the channel); only before the last matrix of a layer it is a step of its own ("even").

    evening.bin has the factors: for each layer those of the matrices "in" (768), "out" (768), "fc" (768) and "proj" (3072), as
    whole eighths of a doubling. They were chosen by how large each channel gets on 115 pictures, and by what is lost for it."""
    eighths = np.fromfile(Path(__file__).with_name("evening.bin"), "i1").reshape(LAYERS, 5376)
    # (Written out: a computer's own powers may differ in the last bit.)
    part = np.array([1, 1.0905077326652577, 1.189207115002721, 1.2968395546510096, 1.4142135623730951, 1.5422108254079407, 1.681792830507429, 1.8340080864093424], "f8")
    w = dict(w)
    for i in range(LAYERS):
        name = f"visual.transformer.resblocks.{i}"
        first, out, fc, last = np.split(np.ldexp(part[eighths[i] & 7], eighths[i] >> 3).astype("f4"), [768, 1536, 2304])
        for n, by in (("ln_1.weight", 1 / first), ("ln_1.bias", 1 / first), ("ln_2.weight", 1 / fc), ("ln_2.bias", 1 / fc),
                      ("attn.in_proj_weight", first), ("attn.out_proj.weight", out), ("mlp.c_fc.weight", fc), ("mlp.c_proj.weight", last)):
            w[f"{name}.{n}"] = w[f"{name}.{n}"] * by
        for n in ("attn.in_proj_weight", "attn.in_proj_bias"):  # the last third of what it makes is what "out" takes in
            a = w[f"{name}.{n}"].copy()
            a[1536:] = (a[1536:].T / out).T
            w[f"{name}.{n}"] = a
        w[f"{name}.even"] = 1 / last
    return w


def picture(w, path):
    """The picture half."""
    g, w = Graph(), evened(w)
    op, num = (lambda kind, *a, **how: g.op("", kind, *a, **how)), (lambda v: g.number("", v))

    def norm(name, x):
        return op("LayerNormalization", x, g.weight(f"{name}.weight", w[f"{name}.weight"]), g.weight(f"{name}.bias", w[f"{name}.bias"]), axis=-1, epsilon=1e-5)

    def matrix(x, name):
        return g.quick(x, name, w[f"{name}weight"].T, w[f"{name}bias"])

    # 14 by 14 squares of 16 by 16 pixels, a mark in front of them that will stand for the whole, and where each one is.
    x = op("Conv", "image", g.weight("squares", w["visual.conv1.weight"]), kernel_shape=[16, 16], strides=[16, 16])
    x = op("Transpose", op("Reshape", x, num([0, 768, 196])), perm=[0, 2, 1])
    mark = op("Expand", g.weight("mark", w["visual.class_embedding"].reshape(1, 1, 768)), op("Concat", op("Shape", x, start=0, end=1), num([1, 768]), axis=0))
    x = norm("visual.ln_pre", op("Add", op("Concat", mark, x, axis=1), g.weight("places", w["visual.positional_embedding"])))
    for i in range(LAYERS):
        name = f"visual.transformer.resblocks.{i}"
        # What each square asks for, offers and holds: one matrix, taken apart in three, with twelve heads side by side.
        y = op("Reshape", matrix(norm(f"{name}.ln_1", x), f"{name}.attn.in_proj_"), num([0, 197, 3, 12, 64]))
        q, k, v = [op("Transpose", op("Gather", y, num(j), axis=2), perm=p) for j, p in enumerate(([0, 2, 1, 3], [0, 2, 3, 1], [0, 2, 1, 3]))]
        y = op("MatMul", op("Softmax", op("Mul", op("MatMul", q, k), g.number("", 0.125, FLOAT)), axis=-1), v)
        y = op("Reshape", op("Transpose", y, perm=[0, 2, 1, 3]), num([0, 197, 768]))
        x = op("Add", x, matrix(y, f"{name}.attn.out_proj."))
        # And what each square makes of that by itself.
        y = matrix(norm(f"{name}.ln_2", x), f"{name}.mlp.c_fc.")
        g.nodes.append(helper.make_node("FastGelu", [y], [f"{name}/gelu"], f"{name}/FastGelu", domain="com.microsoft"))
        x = op("Add", x, matrix(op("Mul", f"{name}/gelu", g.weight(f"{name}.even", w[f"{name}.even"])), f"{name}.mlp.c_proj."))
    # The mark in front, as 512 numbers of length 1.
    x = op("MatMul", op("Gather", norm("visual.ln_post", x), num(0), axis=1), g.weight("visual.proj", w["visual.proj"]))
    op("Div", x, op("ReduceL2", x, num([-1]), keepdims=1), out="image_embeddings")
    g.save(path, "picture", helper.make_tensor_value_info("image", FLOAT, ["n", 3, 224, 224]), helper.make_tensor_value_info("image_embeddings", FLOAT, ["n", 512]),
           doc_string="The picture half of OpenCLIP ViT-B/16 (LAION-2B, MIT licence), weights in 8 bits")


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
    picture(w, folder / "look-picture-2.onnx")
    words(w, folder / "look-words-1.onnx")
    for f in sorted(folder.glob("look-*.onnx")):
        print(hashlib.sha256(f.read_bytes()).hexdigest(), "", f.name, f.stat().st_size, "bytes")
