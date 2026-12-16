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


def test_a_threshold_no_cut_reaches_is_refused_before_export(served):
    import pytest
    from ewsb_ml_harmful_content.models import Served, check_calibrated
    check_calibrated(served)
    for name in ("per_score", "sequence", "light_sequence"):
        with pytest.raises(ValueError, match=name):
            check_calibrated(Served(**{**served.__dict__, name: float("inf")}))


def test_a_constant_column_standardizes_to_zero_not_nan(world, served):
    import numpy as np
    import pytest
    rows = fx.Rows.at(np.flatnonzero(world.test)[:100], 14)
    x = fx.inputs(world, rows, served.embeddings)
    x["post.views"] = np.full(len(rows), 500.0)                 # every row: the same views
    params = fx.fit_params(served.spec, x)
    assert params["views"]["std"] == 1.0
    assert np.isfinite(fx.columns(served.spec, x, params)).all()
    x["post.views"] = np.zeros(len(rows))                       # no views anywhere: no rate prior to fit
    with pytest.raises(ValueError, match="no post.views"):
        fx.fit_params(served.spec, x)
