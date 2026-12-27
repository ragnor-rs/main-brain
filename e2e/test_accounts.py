import re

import pytest

import store
from conversation import ask, catalogue_text, emphasis


@pytest.mark.telegram
@pytest.mark.stack
@pytest.mark.corpus
def test_every_account_of_the_subject_is_listed_by_what_to_type(
    telegram_account, archive_subject, unasserted
):
    held = store.accounts_of(archive_subject)
    if not held:
        unasserted(
            "which accounts are listed",
            "the configured name does not reach exactly one human in the store",
        )
        return

    runs = emphasis(telegram_account, f"/accounts {archive_subject}")
    assert runs, "The bot sent nothing when asked for the accounts."
    typed = [run for message in runs for run in message]
    assert len(typed) == len(set(typed)), f"Two accounts are shown by one name: {typed}"
    unlisted = [
        account.number
        for account in held
        if not any(account.answers_to(run) for run in typed)
    ]
    assert not unlisted, (
        f"The store holds accounts the reply shows no username or number for: {unlisted}. "
        f"What it emphasised: {typed}"
    )


@pytest.mark.telegram
@pytest.mark.stack
@pytest.mark.corpus
def test_one_account_named_twice_is_refused_and_changes_nothing(
    telegram_account, archive_subject, unasserted
):
    held = store.accounts_of(archive_subject)
    if not held:
        unasserted(
            "that one account named twice is refused",
            "the configured name does not reach exactly one human in the store",
        )
        return
    refusal = catalogue_text("backend.ACCOUNTS_THE_SAME")
    assert refusal, "No backend.ACCOUNTS_THE_SAME in the catalogue, so no refusal to look for."

    before = store.joins()
    number = held[0].number
    replies = ask(telegram_account, f"/separate {number} {number}")

    assert replies, "The bot sent nothing when asked to separate an account from itself."
    assert replies[0].startswith(refusal), (
        f"One account named twice was not refused as one account. Delivered: {replies}"
    )
    assert store.joins() == before, "A refused separation changed what the store joins."


@pytest.mark.telegram
@pytest.mark.stack
@pytest.mark.corpus
def test_an_unconfirmed_separation_shows_both_groups_and_changes_nothing(
    telegram_account, unasserted
):
    pair = store.joined_pair()
    if pair is None:
        unasserted(
            "what an unconfirmed separation shows",
            "the store holds no human of exactly two accounts",
        )
        return
    heading = catalogue_text("bot.ACCOUNT_GROUP")
    assert "{0}" in heading, "No numbered bot.ACCOUNT_GROUP in the catalogue to find a group by."

    one, other = pair
    before = store.joins()
    replies = ask(telegram_account, f"/separate {one} {other}")

    assert replies, "The bot sent nothing when asked to separate two accounts."
    reply = "\n".join(replies)
    command = f"/separate {one} {other} confirm"
    assert command in reply, f"The reply does not give the command that confirms it: {reply!r}"

    first, second = (heading.replace("{0}", place) for place in ("1", "2"))
    assert first in reply and second in reply, f"The reply does not show two groups: {reply!r}"
    _, _, groups = reply.replace(command, "").partition(first)
    in_first, _, in_second = groups.partition(second)
    assert carries_whole(in_first, one) and not carries_whole(in_first, other), (
        f"The first group is not the first account's alone: {in_first!r}"
    )
    assert carries_whole(in_second, other) and not carries_whole(in_second, one), (
        f"The second group is not the second account's alone: {in_second!r}"
    )
    assert store.joins() == before, "An unconfirmed separation changed what the store joins."


def carries_whole(text: str, number: str) -> bool:
    return re.search(rf"(?<!\d){re.escape(number)}(?!\d)", text) is not None
