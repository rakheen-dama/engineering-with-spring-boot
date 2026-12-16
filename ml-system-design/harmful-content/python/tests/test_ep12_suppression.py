"""Episode 12 (measured, no ❌): retraining on the system's own logs costs recall where behaviour is the evidence."""

from ewsb_ml_harmful_content import suppression


def test_logs_from_a_system_that_removes_early_teach_less_about_behaviour(world, served):
    logged = suppression.measure(world, served, "logged")
    full = suppression.measure(world, served, "full-information")
    print(f"recall on harmful posts reaching {suppression.REACHED} views: logged {logged['recall_reached']:.3f}, "
          f"full information {full['recall_reached']:.3f}; harmful posts logged young: {logged['logged_young']:.2f}")
    assert full["recall_reached"] - logged["recall_reached"] >= suppression.MIN_GAP
