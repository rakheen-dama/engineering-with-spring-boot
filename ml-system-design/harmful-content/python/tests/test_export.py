"""The exported graphs compute what the Python models compute."""

import numpy as np

from ewsb_ml_harmful_content import features as fx
from ewsb_ml_harmful_content import train


def test_onnx_graphs_match_the_python_models(world, served):
    p = world.posts
    encoder, head = served.heavy.encoder_onnx(), served.heavy.head_onnx()
    light = train.light_onnx(served, p.text.shape[1] + p.image.shape[1] + len(fx.column_names(served.spec)))
    onnx = train.OnnxServed(served, encoder, head, light)
    test = np.flatnonzero(world.test)[:2_000]
    rows = fx.Rows(test, np.random.default_rng(0).integers(0, 15, len(test)))
    assert np.abs(onnx.heavy_logit(world, rows) - served.heavy_logit(world, rows)).max() < 1e-3
    assert np.abs(onnx.light_score(world, rows) - served.light_score(world, rows)).max() < 1e-3


def test_floats_round_trip_through_their_shortest_decimal():
    values = np.random.default_rng(1).normal(size=1_000).astype(np.float32)
    assert (np.array(train.f32(values), dtype=np.float32) == values).all()



def test_the_exported_spec_is_the_one_the_models_were_trained_with(tmp_path):
    import yaml
    spec = fx.load_spec()
    train.write_spec(spec, tmp_path / "default.yaml")
    assert (tmp_path / "default.yaml").read_text() == fx.SPEC_PATH.read_text()
    other = {**spec, "smoothing": {"pseudo_views": 99}}
    train.write_spec(other, tmp_path / "other.yaml")
    assert yaml.safe_load((tmp_path / "other.yaml").read_text()) == other
