"""One world and one served model for the whole session (the default seed): every episode reads them."""

import pytest

from ewsb_ml_feature_engineering import data, train


@pytest.fixture(scope="session")
def world():
    return data.generate(data.Config())


@pytest.fixture(scope="session")
def served(world):
    return train.fit_served(world)
