"""Signing in to the app, end to end: a code from the bot, a session from the backend, and an end.

**What only a running stack can say.** The hermetic suites hold each half — `SignInApiTest` the
backend's guard and routes, `HandlerTest` the bot asking for a code for the sender it admitted —
but not that the two meet: that the code the bot delivers is one the backend will take, that the
port the app is meant to reach is published and answers, and that a session the backend issued
opens a route and stops opening it once ended.

**What the app is played by here is plain HTTP**, from the host, at the port the backend publishes
for it. The read it makes is the advisory one, because that costs no model call: what is under test
is admission, and which route answers once admitted is the rest of the suite's business.

**No `corpus` marker.** Nothing here reads indexed material, so it runs on a cold deploy, and it
costs round trips and no model call.
"""

import json
import urllib.error
import urllib.request

import pytest

from conversation import ask, emphasis
from stack import app_address


def _call(method: str, path: str, body: dict | None = None, token: str | None = None):
    """The status and parsed body of one request to the app's listener."""
    request = urllib.request.Request(
        f"http://{app_address()}{path}",
        method=method,
        data=json.dumps(body).encode() if body is not None else None,
        headers={"Content-Type": "application/json"} if body is not None else {},
    )
    if token:
        request.add_header("Authorization", f"Bearer {token}")
    try:
        with urllib.request.urlopen(request, timeout=30) as response:
            raw = response.read()
            return response.status, json.loads(raw) if raw else None
    except urllib.error.HTTPError as refused:
        raw = refused.read()
        return refused.code, json.loads(raw) if raw else None


@pytest.mark.telegram
@pytest.mark.stack
def test_a_code_from_the_bot_signs_the_app_in_and_signing_out_ends_it(telegram_account):
    replies = emphasis(telegram_account, "/login")
    assert len(replies) == 1 and replies[0], (
        f"/login was not answered with one message carrying the code set off. Emphasis: {replies}. "
        f"Nothing is asked of a model here, so the bot did not admit the sender, or the backend "
        f"refused to issue a code."
    )
    code = replies[0][0]

    status, signed_in = _call("POST", "/sign-in", {"code": code})
    assert status == 200, f"The code the bot delivered was refused: {status} {signed_in}"
    token = signed_in["token"]

    status, _ = _call("GET", "/unresolved?limit=1", token=token)
    assert status == 200, f"A session the backend just issued did not open a route: {status}"

    status, _ = _call("POST", "/sign-in", {"code": code})
    assert status == 401, f"A code worked twice: {status}"

    status, _ = _call("POST", "/sign-out", token=token)
    assert status == 204, f"Signing out was not accepted: {status}"

    status, refused = _call("GET", "/unresolved?limit=1", token=token)
    assert status == 401, f"A session still opened a route after signing out: {status} {refused}"


@pytest.mark.telegram
@pytest.mark.stack
def test_logout_in_the_bot_ends_the_app_session_from_another_device(telegram_account):
    replies = emphasis(telegram_account, "/login")
    assert len(replies) == 1 and replies[0], f"/login delivered no code set off: {replies}"
    status, signed_in = _call("POST", "/sign-in", {"code": replies[0][0]})
    assert status == 200, f"The code the bot delivered was refused: {status} {signed_in}"
    token = signed_in["token"]

    said = ask(telegram_account, "/logout")
    assert said, "/logout was answered with nothing."

    status, _ = _call("GET", "/unresolved?limit=1", token=token)
    assert status == 401, f"A session still opened a route after /logout in the bot: {status}"


@pytest.mark.stack
def test_the_app_listener_admits_nobody_without_a_session():
    status, refused = _call("GET", "/unresolved?limit=1")

    assert status == 401, f"The app's listener answered a request carrying nothing: {status}"
    assert refused == {"key": "REQUEST_UNAUTHORISED"}, f"The refusal carried no key: {refused}"
