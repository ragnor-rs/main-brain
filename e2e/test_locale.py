"""A reader is answered in the language their client reports.

**The locale reaches the bot only through the platform**, as the language code on the sender, so
the one place the whole path can be seen is a real client reporting a language and the message
that comes back. The hermetic suite in `:bot` holds the rest: that every key has an English entry,
that a tag resolves to its language, and that a missing entry falls back.

**Asked with the command list, because it is the cheapest reply there is.** It is answered at the
interface's own edge, reaching neither the backend nor a model, so this costs one round trip and
runs on a cold deploy — no `corpus` marker. What is asserted is that the reply is the English
bundle's text and not the Russian one's, read from the two bundles rather than restated.

Every other case in this suite reports Russian, which is what lets them read the Russian bundle.
Each client sends its own language when it connects, so this one reporting English does not carry
over to the cases after it.
"""

import pytest

from conversation import ask, bundle, catalogue_text

ENGLISH = "en"


@pytest.mark.telegram
@pytest.mark.stack
def test_a_client_reporting_english_gets_the_command_list_in_english(telegram_account):
    english = catalogue_text("bot.HELP", bundle(ENGLISH))
    russian = catalogue_text("bot.HELP", bundle("ru"))
    assert english and russian and english != russian, (
        "The two bundles do not both carry a distinct bot.HELP, so this case cannot tell one "
        "language from the other."
    )

    replies = ask(telegram_account, "/help", language=ENGLISH)
    assert len(replies) == 1, (
        f"/help from a client reporting English was answered in {len(replies)} messages: {replies}"
    )
    assert replies[0].startswith(english), (
        f"A client reporting English was not answered from the English bundle. It opens "
        f"{replies[0][:80]!r}; the English bundle opens {english[:80]!r}"
        + (" — which is the Russian text, so the locale did not arrive or did not ship."
           if replies[0].startswith(russian) else ".")
    )
