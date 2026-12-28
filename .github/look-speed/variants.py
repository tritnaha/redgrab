#!/usr/bin/env python3
"""How long one look of the picture check takes on this computer, for the file the app fetches and for other ways of writing the same model down.

    variants.py <open_clip_model.safetensors> <folder> [part of a variant's name ...]

A tool for measuring (.github/workflows/look-speed.yml runs it on an ARM processor, the kind a phone has): nothing of it is
published or used by the app. It prints times, and how close each variant's numbers are to those of the model in 32 bits, on
made-up pictures. Whether a variant is good enough is decided on real ones, elsewhere.
"""
import importlib.util
import json
import sys
import time
from collections import defaultdict
from pathlib import Path

import numpy as np
from onnx import OperatorSetIdProto, helper, numpy_helper, save_model

spec = importlib.util.spec_from_file_location("maker", Path(__file__).resolve().parent.parent / "look" / "make-model.py")
maker = importlib.util.module_from_spec(spec)
spec.loader.exec_module(maker)
FLOAT, INT64 = maker.FLOAT, maker.INT64


def nbits(a, bits, block, symmetric):
    """Rows in, columns out, in 4 or 8 bits, as MatMulNBits wants them: [columns, blocks, bytes], a scale per block, a zero per block or none."""
    rows, columns = a.shape
    b = a.T.reshape(columns, rows // block, block).astype("f4")
    top = 2**bits - 1
    if symmetric:
        far = np.take_along_axis(b, np.abs(b).argmax(-1)[..., None], -1)
        scale = far / -(2 ** (bits - 1))
        q = np.clip(np.round(b / np.where(scale == 0, 1, scale)) + 2 ** (bits - 1), 0, top).astype("u1")
        zero = None
    else:
        low, high = np.minimum(b.min(-1, keepdims=True), 0), np.maximum(b.max(-1, keepdims=True), 0)
        scale = (high - low) / top
        there = np.where(scale == 0, 1, scale)
        zero = np.clip(np.round(-low / there), 0, top).astype("u1")
        q = np.clip(np.round(b / there) + zero, 0, top).astype("u1")
        zero = zero.reshape(columns, -1)
    if bits == 4:
        q = q[..., 0::2] | (q[..., 1::2] << 4)
        if zero is not None:
            zero = np.concatenate([zero, np.zeros((columns, zero.shape[1] % 2), "u1")], 1)
            zero = zero[:, 0::2] | (zero[:, 1::2] << 4)
    return q, scale.reshape(-1).astype("f4"), None if zero is None else zero.reshape(-1)


def write(w, path, times, attention="plain", gelu="erf", px=224, bias_in=False, head=None):
    """The picture half written short: no question in it about a size that is known."""
    g, n = maker.Graph(), 0
    side = px // 16
    marks = side * side + 1

    def op(kind, *a, **how):
        return g.op("", kind, *a, **how)

    def ms(kind, *a, **how):
        nonlocal n
        n += 1
        g.nodes.append(helper.make_node(kind, a, [f"m{n}"], f"m{n}", domain="com.microsoft", **how))
        return f"m{n}"

    def norm(name, x):
        return op("LayerNormalization", x, g.weight(f"{name}.weight", w[f"{name}.weight"]), g.weight(f"{name}.bias", w[f"{name}.bias"]), axis=-1, epsilon=1e-5)

    def matrix(x, name, a, bias):
        if times == "float":
            y = op("MatMul", x, g.weight(f"{name}.w", a))
        elif times == "dynamic":
            most = np.abs(a).max(0)
            scale = np.where(most == 0, 1, most / 127).astype("f4")
            q = np.clip(np.round(a / scale), -127, 127).astype("i1")
            return ms("DynamicQuantizeMatMul", x, g.weight(f"{name}.q", q), g.weight(f"{name}.s", scale), g.weight(f"{name}.z", np.zeros(a.shape[1], "i1")), g.weight(f"{name}.b", bias))
        else:
            bits, block, symmetric, level = times
            q, scale, zero = nbits(a, bits, block, symmetric)
            given = [x, g.weight(f"{name}.q", q), g.weight(f"{name}.s", scale)] + ([] if zero is None else [g.weight(f"{name}.z", zero)])
            y = ms("MatMulNBits", *given, K=a.shape[0], N=a.shape[1], accuracy_level=level, bits=bits, block_size=block)
        return op("Add", y, g.weight(f"{name}.b", bias)) if bias is not None else y

    num = lambda v: g.number("", v)
    v = "visual."
    x = op("Conv", "image", g.weight("conv", w[f"{v}conv1.weight"]), kernel_shape=[16, 16], strides=[16, 16])
    x = op("Transpose", op("Reshape", x, num([0, 768, side * side])), perm=[0, 2, 1])
    mark = op("Expand", g.weight("mark", w[f"{v}class_embedding"].reshape(1, 1, 768)), op("Concat", op("Shape", x, start=0, end=1), num([1, 768]), axis=0))
    where = w[f"{v}positional_embedding"]
    if side != 14:  # the places in between, as OpenCLIP does it for another size (here only for the time it takes)
        i = np.linspace(0, 13, side).round().astype(int)
        where = np.concatenate([where[:1], where[1:].reshape(14, 14, 768)[i][:, i].reshape(-1, 768)])
    x = norm(f"{v}ln_pre", op("Add", op("Concat", mark, x, axis=1), g.weight("where", where)))
    for i in range(maker.LAYERS):
        name = f"{v}transformer.resblocks.{i}"
        y, last = norm(f"{name}.ln_1", x), i == maker.LAYERS - 1
        a, b = w[f"{name}.attn.in_proj_weight"].T, w[f"{name}.attn.in_proj_bias"]
        y = matrix(y, f"{name}.in", a, b)
        if attention == "mha":
            q, k, u = [op("Slice", y, num([j * 768]), num([j * 768 + 768]), num([2])) for j in range(3)]
            y = ms("MultiHeadAttention", q, k, u, num_heads=12)
        else:
            y = op("Reshape", y, num([0, marks, 3, 12, 64]))
            q, k, u = [op("Transpose", op("Gather", y, num(j), axis=2), perm=p) for j, p in enumerate(([0, 2, 1, 3], [0, 2, 3, 1], [0, 2, 1, 3]))]
            y = op("MatMul", op("Softmax", op("Mul", op("MatMul", q, k), g.number("", 0.125, FLOAT)), axis=-1), u)
            y = op("Reshape", op("Transpose", y, perm=[0, 2, 1, 3]), num([0, marks, 768]))
        x = op("Add", x, matrix(y, f"{name}.out", w[f"{name}.attn.out_proj.weight"].T, w[f"{name}.attn.out_proj.bias"]))
        y = matrix(norm(f"{name}.ln_2", x), f"{name}.fc", w[f"{name}.mlp.c_fc.weight"].T, w[f"{name}.mlp.c_fc.bias"])
        if gelu == "erf":
            y = op("Mul", op("Mul", y, op("Add", op("Erf", op("Div", y, g.number("", 2**0.5, FLOAT))), g.number("", 1, FLOAT))), g.number("", 0.5, FLOAT))
        else:
            y = ms("Gelu", y)
        x = op("Add", x, matrix(y, f"{name}.proj", w[f"{name}.mlp.c_proj.weight"].T, w[f"{name}.mlp.c_proj.bias"]))
    x = op("MatMul", op("Gather", norm(f"{v}ln_post", x), num(0), axis=1), g.weight("proj", w[f"{v}proj"]))
    op("Div", x, op("ReduceL2", x, num([-1]), keepdims=1), out="image_embeddings")
    g.save(path, "picture", helper.make_tensor_value_info("image", FLOAT, ["n", 3, px, px]), helper.make_tensor_value_info("image_embeddings", FLOAT, ["n", 512]))


def half(given, path):
    """The same in 16-bit floating point, numbers in and out as before."""
    import onnx
    from onnxruntime.transformers.float16 import convert_float_to_float16

    save_model(convert_float_to_float16(onnx.load(given), keep_io_types=True), path)


def pictures(count, px=224):
    """Made up: soft patches of colour, brought to the range the model expects."""
    r, out = np.random.default_rng(7), []
    for i in range(count):
        n = int(r.integers(3, 12))
        small = r.normal(0, 1.1, (3, n, n))
        at = np.linspace(0, n - 1.001, px)
        lo, part = at.astype(int), at - at.astype(int)
        a = small[:, lo] * (1 - part)[None, :, None] + small[:, lo + 1 - (lo + 1 >= n)] * part[None, :, None]
        a = a[:, :, lo] * (1 - part) + a[:, :, lo + 1 - (lo + 1 >= n)] * part
        out.append(a + r.normal(0, 0.05, a.shape))
    return np.stack(out).astype("f4")


def open_(path, threads, spin, more=(), profile=None):
    import onnxruntime as ort

    o = ort.SessionOptions()
    o.intra_op_num_threads = threads
    o.add_session_config_entry("session.intra_op.allow_spinning", str(int(spin)))
    for k, v in more:
        o.add_session_config_entry(k, v)
    if profile:
        o.enable_profiling, o.profile_file_prefix = True, str(profile)
    return ort.InferenceSession(str(path), o, providers=["CPUExecutionProvider"])


def clock(s, x, runs):
    name = s.get_inputs()[0].name
    for _ in range(3):
        s.run(None, {name: x})
    took = []
    for _ in range(runs):
        t = time.perf_counter()
        s.run(None, {name: x})
        took.append((time.perf_counter() - t) * 1000)
    return float(np.median(took)), min(took)


def steps(path, x, folder):
    """Which kinds of step the time goes to, with 4 threads."""
    s = open_(path, 4, False, profile=folder / "profile")
    name = s.get_inputs()[0].name
    for _ in range(8):
        s.run(None, {name: x})
    took = defaultdict(float)
    for e in json.loads(Path(s.end_profiling()).read_text()):
        if e.get("cat") == "Node" and e["name"].endswith("_kernel_time"):
            took[e["args"]["op_name"]] += e["dur"] / 8000
    return " · ".join(f"{k} {v:.1f}" for k, v in sorted(took.items(), key=lambda t: -t[1])[:8])


THREADS = ((1, False), (2, False), (3, False), (4, False), (4, True))
BF16 = (("mlas.enable_gemm_fastmath_arm64_bfloat16", "1"),)


def main():
    w, folder, only = maker.read(sys.argv[1]), Path(sys.argv[2]), sys.argv[3:]
    folder.mkdir(parents=True, exist_ok=True)
    new = lambda *a, **k: (lambda p: write(w, p, *a, **k))
    made = {
        "as shipped": (lambda p: maker.picture(w, p), ()),
        "short, float": (new("float"), ()),
        "short, float, bf16": (new("float"), BF16),
        "short, float, one attention step": (new("float", "mha", "own"), ()),
        "short, float, one attention step, bf16": (new("float", "mha", "own"), BF16),
        "short, 8 bits, block 32": (new((8, 32, False, 4)), ()),
        "short, 8 bits, block 32, one attention step": (new((8, 32, False, 4), "mha", "own"), ()),
        "short, 8 bits, block 32, one attention step, bf16": (new((8, 32, False, 4), "mha", "own"), BF16),
        "short, 8 bits, block 128, one attention step": (new((8, 128, False, 4), "mha", "own"), ()),
        "short, 8 bits symmetric, block 32, one attention step": (new((8, 32, True, 4), "mha", "own"), ()),
        "short, 4 bits, block 32, one attention step": (new((4, 32, False, 4), "mha", "own"), ()),
        "short, 4 bits symmetric, block 32, one attention step": (new((4, 32, True, 4), "mha", "own"), ()),
        "short, 8 bits a column": (new("dynamic"), ()),
        "short, 8 bits a column, one attention step": (new("dynamic", "mha", "own"), ()),
        "short, 8 bits a column, one attention step, bf16": (new("dynamic", "mha", "own"), BF16),
        "short, 16-bit float": (lambda p: (write(w, folder / "f.onnx", "float"), half(folder / "f.onnx", p)), ()),
        "short, 8 bits a column, one attention step, 160 pixels": (new("dynamic", "mha", "own", 160), ()),
        "short, float, one attention step, bf16, 160 pixels": (new("float", "mha", "own", 160), BF16),
    }
    x, true = pictures(24), None
    write(w, folder / "true.onnx", "float")
    s = open_(folder / "true.onnx", 4, True)
    true = np.concatenate([s.run(None, {"image": x[i : i + 1]})[0] for i in range(len(x))])
    print("| variant | MB | like 32 bits, least | 1 thread | 2 | 3 | 4 | 4, waiting actively | most of it (ms, 4 threads) |\n|---|---|---|---|---|---|---|---|---|", flush=True)
    for name, (make, more) in made.items():
        if only and not any(o in name for o in only):
            continue
        p = folder / "v.onnx"
        p.unlink(missing_ok=True)
        try:
            make(p)
            px = 160 if "160" in name else 224
            y = pictures(24, px)
            s = open_(p, 4, True, more)
            got = np.concatenate([s.run(None, {"image": y[i : i + 1]})[0] for i in range(len(y))])
            like = "" if px != 224 else f"{(got * true).sum(1).min():.4f}"
            cells = []
            for threads, spin in THREADS:
                med, least = clock(open_(p, threads, spin, more), y[:1], 8 if threads == 1 else 14)
                cells.append(f"{med:.0f} ({least:.0f})")
            print(f"| {name} | {p.stat().st_size / 1e6:.0f} | {like} | " + " | ".join(cells) + f" | {steps(p, y[:1], folder)} |", flush=True)
        except Exception as e:
            print(f"| {name} | didn't run: {type(e).__name__} {str(e)[:160]!r} |", flush=True)


if __name__ == "__main__":
    if len(sys.argv) < 3:
        sys.exit(__doc__)
    main()
