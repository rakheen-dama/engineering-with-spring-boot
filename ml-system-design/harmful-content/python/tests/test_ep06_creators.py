"""Episode 6: the creator's vector predicts harm for creators who joined after training: AUC >= the bound."""

import pytest

from ewsb_ml_harmful_content import creators


def contract(world, option):
    m = creators.measure(world, option)
    print(f"{option}: AUC train {m['train_auc']:.3f}, old creators {m['old_creator_auc']:.3f}, "
          f"new creators {m['new_creator_auc']:.3f} ({m['new_creator_posts']} posts, {m['new_creator_harmful']} harmful)")
    assert m["new_creator_auc"] >= creators.NEW_CREATOR_AUC_BOUND


@pytest.mark.known_broken
def test_id_embedding(world):
    contract(world, "id-embedding")


@pytest.mark.known_broken
def test_transductive(world):
    contract(world, "transductive")


def test_inductive(world):
    contract(world, "inductive")


def test_the_transductive_embedding_works_for_creators_it_knows(world):
    assert creators.measure(world, "transductive")["old_creator_auc"] >= 0.65
