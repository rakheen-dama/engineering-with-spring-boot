"""What `train` hands to Java: the ONNX model scores like scikit-learn, and the golden file is self-consistent."""

import json

import numpy as np
import pytest

from ewsb_ml_feature_engineering import features as fx
from ewsb_ml_feature_engineering import train


@pytest.fixture(scope="module")
def exported(world, served, tmp_path_factory):
    out = tmp_path_factory.mktemp("ml")
    train.export(world, served, out)
    return out


def test_onnx_scores_like_scikit_learn(served, exported):
    X = served.X[:5_000]
    onnx = train.onnx_scores((exported / "main/model.onnx").read_bytes(), X)
    sklearn = served.model.predict_proba(X.astype(np.float32))[:, 1]
    assert np.abs(onnx - sklearn).max() <= 1e-5


def test_params_name_the_spec_columns(served, exported):
    params = json.loads((exported / "main/feature_params.json").read_text())
    assert params["columns"] == fx.column_names(served.spec)
    assert len(params["drift_reference"]["edges"]) == 9
    assert (exported / "main/features.yaml").read_text() == fx.SPEC_PATH.read_text()


def test_golden_cases_cover_the_edges(exported):
    golden = json.loads((exported / "test/golden.json").read_text())
    cases = golden["cases"]
    assert len(cases) == train.GOLDEN_CASES
    assert sum(c["inputs"]["creator_decided"] == 0 for c in cases) >= 40       # cold start
    assert sum(c["inputs"]["device_creators"] > 1 for c in cases) >= 30        # shared devices
    on_edge = [c for c in cases if any(at == c["at"] - 3600 for _, at in c["events"])]
    assert len(on_edge) >= 30                                                  # events on the window's edge
    assert all(at <= c["at"] for c in cases for _, at in c["events"])          # nothing after T
    assert any(c["flagged"] for c in cases) and not all(c["flagged"] for c in cases)


def test_golden_scores_replay_through_onnx(exported):
    golden = json.loads((exported / "test/golden.json").read_text())
    X = np.array([c["columns"] for c in golden["cases"]], dtype=np.float32)
    scores = train.onnx_scores((exported / "main/model.onnx").read_bytes(), X)
    assert np.abs(scores - [c["score"] for c in golden["cases"]]).max() <= 1e-6
