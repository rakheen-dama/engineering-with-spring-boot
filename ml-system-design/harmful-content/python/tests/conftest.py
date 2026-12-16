"""One world and one served system for the whole session (the default seed): every episode reads them."""

import pytest

from ewsb_ml_harmful_content import data, models


@pytest.fixture(scope="session")
def world():
    return data.generate(data.Config())


@pytest.fixture(scope="session")
def served(world):
    return models.fit_served(world)
