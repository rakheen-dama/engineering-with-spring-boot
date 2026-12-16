"""The heavy model: a small late-fusion network, written in numpy so every piece is visible.

    text  -> text tower  (dense + ReLU) --.
                                           concat = the content embedding -> (+ other features) -> dense + ReLU -> heads
    image -> image tower (dense + ReLU) --'

The towers are the "encoder": they read only the content, so their output can be cached by content hash and reused
when behaviour changes (episode 11b). The head is the small "update network" that merges the embedding with
creator and behaviour features. Heads are a list: a binary head (sigmoid + cross-entropy), a group of
mutually exclusive classes (softmax + cross-entropy) or a regression (identity + squared error). Each head has its
own loss weight and a mask of the rows that have its label, so one network can learn harm from a few gold labels and
report rates from every post (episode 3).

Exported to ONNX as two graphs, encoder and head, with plain MatMul/Add/Relu/Concat/Sigmoid/Softmax nodes.
"""

from dataclasses import dataclass

import numpy as np


@dataclass(frozen=True)
class Head:
    name: str
    size: int = 1
    loss: str = "bce"       # bce | softmax | mse
    weight: float = 1.0


@dataclass
class Shape:
    text: int
    image: int
    other: int
    tower: int = 16
    hidden: int = 32


def _relu(x):
    return np.maximum(x, 0)


def _sigmoid(x):
    return 1 / (1 + np.exp(-np.clip(x, -40, 40)))


def _softmax(x):
    e = np.exp(x - x.max(axis=1, keepdims=True))
    return e / e.sum(axis=1, keepdims=True)


class Mlp:
    def __init__(self, shape: Shape, heads: list[Head], seed: int = 0):
        self.shape, self.heads = shape, heads
        rng = np.random.default_rng(seed)
        s = shape

        def dense(n_in, n_out):
            return [rng.normal(0, np.sqrt(2 / max(n_in, 1)), (n_in, n_out)), np.zeros(n_out)]

        self.p = {}
        if s.text:
            self.p["Wt"], self.p["bt"] = dense(s.text, s.tower)
        if s.image:
            self.p["Wi"], self.p["bi"] = dense(s.image, s.tower)
        self.p["W1"], self.p["b1"] = dense(self.embedding_size + s.other, s.hidden)
        self.p["W2"], self.p["b2"] = dense(s.hidden, sum(h.size for h in heads))
        self.p["W2"] *= 0.5

    @property
    def embedding_size(self) -> int:
        return self.shape.tower * ((self.shape.text > 0) + (self.shape.image > 0))

    # -- forward ---------------------------------------------------------------------------------------------------

    def encode(self, text=None, image=None):
        parts = []
        if self.shape.text:
            parts.append(_relu(text @ self.p["Wt"] + self.p["bt"]))
        if self.shape.image:
            parts.append(_relu(image @ self.p["Wi"] + self.p["bi"]))
        return np.concatenate(parts, axis=1) if parts else None

    def head_logits(self, embedding, other):
        z = np.concatenate([x for x in (embedding, other) if x is not None and x.shape[1]], axis=1)
        h = _relu(z @ self.p["W1"] + self.p["b1"])
        return h @ self.p["W2"] + self.p["b2"]

    def _split(self, out):
        i, parts = 0, {}
        for h in self.heads:
            parts[h.name] = out[:, i:i + h.size]
            i += h.size
        return parts

    def predict(self, text=None, image=None, other=None) -> dict:
        """Each head's output after its activation: probabilities for bce/softmax, values for mse."""
        logits = self._split(self.head_logits(self.encode(text, image), other))
        out = {}
        for h in self.heads:
            x = logits[h.name]
            out[h.name] = (_sigmoid(x)[:, 0] if h.size == 1 else _sigmoid(x)) if h.loss == "bce" else \
                _softmax(x) if h.loss == "softmax" else x[:, 0] if h.size == 1 else x
        return out

    def logit(self, name, text=None, image=None, other=None) -> np.ndarray:
        return self._split(self.head_logits(self.encode(text, image), other))[name][:, 0]

    # -- training --------------------------------------------------------------------------------------------------

    def fit(self, targets: dict, text=None, image=None, other=None, masks: dict | None = None, weights=None,
            epochs: int = 30, batch: int = 256, lr: float = 3e-3, l2: float = 1e-4, seed: int = 0):
        """targets[name]: labels per row (bce: 0/1, shape [n] or [n, size]; softmax: [n, size] target
        distribution; mse: values). masks[name]: rows that carry that head's label (default all).
        weights: per-row loss weights (default 1)."""
        n = len(next(iter(targets.values())))
        masks = masks or {}
        weights = np.ones(n) if weights is None else np.asarray(weights, float)
        rng = np.random.default_rng(seed)
        m = {k: np.zeros_like(v) for k, v in self.p.items()}
        v = {k: np.zeros_like(x) for k, x in self.p.items()}
        step = 0
        for _ in range(epochs):
            order = rng.permutation(n)
            for start in range(0, n, batch):
                idx = order[start:start + batch]
                grads = self._grads(idx, targets, text, image, other, masks, weights)
                step += 1
                for k in self.p:
                    g = grads[k] + l2 * self.p[k]
                    m[k] = 0.9 * m[k] + 0.1 * g
                    v[k] = 0.999 * v[k] + 0.001 * g * g
                    self.p[k] -= lr * (m[k] / (1 - 0.9 ** step)) / (np.sqrt(v[k] / (1 - 0.999 ** step)) + 1e-8)
        return self

    def _grads(self, idx, targets, text, image, other, masks, weights):
        s, p = self.shape, self.p
        T = text[idx] if s.text else None
        I = image[idx] if s.image else None
        O = other[idx] if s.other else None
        pre_t = T @ p["Wt"] + p["bt"] if s.text else None
        pre_i = I @ p["Wi"] + p["bi"] if s.image else None
        parts = [x for x in (_relu(pre_t) if s.text else None, _relu(pre_i) if s.image else None, O) if x is not None]
        z = np.concatenate(parts, axis=1)
        pre1 = z @ p["W1"] + p["b1"]
        h = _relu(pre1)
        out = h @ p["W2"] + p["b2"]

        w = weights[idx]
        d_out = np.zeros_like(out)
        i = 0
        for head in self.heads:
            x = out[:, i:i + head.size]
            y = np.asarray(targets[head.name])[idx].reshape(len(idx), -1).astype(float)
            mask = (np.asarray(masks[head.name])[idx] if head.name in masks else np.ones(len(idx), bool)).astype(float)
            rw = w * mask
            denom = max(rw.sum(), 1e-9)
            if head.loss == "bce":
                g = _sigmoid(x) - y
            elif head.loss == "softmax":
                g = _softmax(x) - y
            else:
                g = 2 * (x - y)
            d_out[:, i:i + head.size] = head.weight * g * (rw / denom)[:, None]
            i += head.size

        grads = {"W2": h.T @ d_out, "b2": d_out.sum(0)}
        d_h = d_out @ p["W2"].T * (pre1 > 0)
        grads["W1"], grads["b1"] = z.T @ d_h, d_h.sum(0)
        d_z = d_h @ p["W1"].T
        col = 0
        if s.text:
            d_t = d_z[:, col:col + s.tower] * (pre_t > 0)
            grads["Wt"], grads["bt"] = T.T @ d_t, d_t.sum(0)
            col += s.tower
        if s.image:
            d_i = d_z[:, col:col + s.tower] * (pre_i > 0)
            grads["Wi"], grads["bi"] = I.T @ d_i, d_i.sum(0)
        return grads

    # -- export ----------------------------------------------------------------------------------------------------

    def encoder_onnx(self) -> bytes:
        """Inputs text float32[n, text], image float32[n, image]; output embedding float32[n, embedding]."""
        from onnx import TensorProto, helper
        nodes, inits, inputs, parts = [], [], [], []
        for name, dim, w, b in (("text", self.shape.text, "Wt", "bt"), ("image", self.shape.image, "Wi", "bi")):
            if not dim:
                continue
            inputs.append(helper.make_tensor_value_info(name, TensorProto.FLOAT, ["n", dim]))
            inits += [_init(helper, w, self.p[w]), _init(helper, b, self.p[b])]
            nodes += [helper.make_node("MatMul", [name, w], [f"{name}_mm"]),
                      helper.make_node("Add", [f"{name}_mm", b], [f"{name}_pre"]),
                      helper.make_node("Relu", [f"{name}_pre"], [f"{name}_h"])]
            parts.append(f"{name}_h")
        nodes.append(helper.make_node("Concat", parts, ["embedding"], axis=1))
        out = helper.make_tensor_value_info("embedding", TensorProto.FLOAT, ["n", self.embedding_size])
        return _model(helper, nodes, "encoder", inputs, [out], inits)

    def head_onnx(self) -> bytes:
        """Inputs embedding float32[n, embedding], other float32[n, other]. Outputs logits float32[n, heads] (raw,
        in head order) and scores float32[n, heads] (each head's activation applied)."""
        from onnx import TensorProto, helper
        inputs, cat = [], []
        if self.embedding_size:
            inputs.append(helper.make_tensor_value_info("embedding", TensorProto.FLOAT, ["n", self.embedding_size]))
            cat.append("embedding")
        if self.shape.other:
            inputs.append(helper.make_tensor_value_info("other", TensorProto.FLOAT, ["n", self.shape.other]))
            cat.append("other")
        inits = [_init(helper, k, self.p[k]) for k in ("W1", "b1", "W2", "b2")]
        nodes = [helper.make_node("Concat", cat, ["z"], axis=1),
                 helper.make_node("MatMul", ["z", "W1"], ["z1"]), helper.make_node("Add", ["z1", "b1"], ["pre1"]),
                 helper.make_node("Relu", ["pre1"], ["h"]),
                 helper.make_node("MatMul", ["h", "W2"], ["o1"]), helper.make_node("Add", ["o1", "b2"], ["logits"])]
        starts = np.cumsum([0] + [h.size for h in self.heads])
        inits.append(_init(helper, "axis1", np.array([1], np.int64)))
        outs = []
        for k, head in enumerate(self.heads):
            lo, hi = f"{head.name}_lo", f"{head.name}_hi"
            inits += [_init(helper, lo, np.array([starts[k]], np.int64)),
                      _init(helper, hi, np.array([starts[k + 1]], np.int64))]
            nodes.append(helper.make_node("Slice", ["logits", lo, hi, "axis1"], [f"{head.name}_x"]))
            op = {"bce": "Sigmoid", "softmax": "Softmax", "mse": "Identity"}[head.loss]
            attrs = {"axis": 1} if op == "Softmax" else {}
            nodes.append(helper.make_node(op, [f"{head.name}_x"], [f"{head.name}_y"], **attrs))
            outs.append(f"{head.name}_y")
        nodes.append(helper.make_node("Concat", outs, ["scores"], axis=1))
        size = int(starts[-1])
        outputs = [helper.make_tensor_value_info("logits", TensorProto.FLOAT, ["n", size]),
                   helper.make_tensor_value_info("scores", TensorProto.FLOAT, ["n", size])]
        return _model(helper, nodes, "head", inputs, outputs, inits)


def _init(helper, name, array):
    from onnx import numpy_helper
    a = np.asarray(array)
    return numpy_helper.from_array(a.astype(np.float32) if a.dtype.kind == "f" else a, name)


def _model(helper, nodes, name, inputs, outputs, inits) -> bytes:
    graph = helper.make_graph(nodes, name, inputs, outputs, inits)
    model = helper.make_model(graph, opset_imports=[helper.make_opsetid("", 17)])
    model.ir_version = 9
    return model.SerializeToString()
