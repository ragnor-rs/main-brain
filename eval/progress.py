"""What a run is doing while it does it: one timestamped line at a time, shown as it is written.

**Shown live, past the runner's capture.** pytest captures what a fixture prints and shows it only
next to a failure, so on a passing run the wait for the corpus and the asking of every case used to
write nothing after the case list — twenty minutes and more in which a long research case and a hung
stack looked the same. A line written here goes to the terminal at once, with capture suspended
for that one write, whether the run will pass or fail.

**Timestamped**, because what a reader needs from a silent stretch is how long it has been silent.

A run outside pytest — a module imported by hand — has no capture to suspend, and its lines are
printed and flushed.
"""

import time

# The runner's configuration, set when the suite configures itself. None outside a pytest run.
_CONFIG = [None]

# How long a wait may go without a line, which is what tells a slow stage from a stopped suite.
HEARTBEAT_SECONDS = 60


def attach(config) -> None:
    """Write through [config]'s capture manager from now on."""
    _CONFIG[0] = config


def say(message: str) -> None:
    """Write [message] now, prefixed with the wall-clock time."""
    line = f"{time.strftime('%H:%M:%S')} {message}"
    config = _CONFIG[0]
    plugins = config.pluginmanager if config is not None else None
    capture = plugins.getplugin("capturemanager") if plugins else None
    terminal = plugins.getplugin("terminalreporter") if plugins else None
    if capture is None or terminal is None:
        print(line, flush=True)
        return
    # The runner's own writer, which starts a fresh line where `-v` left a test's name unfinished.
    with capture.global_and_fixture_disabled():
        terminal.write_line(line)
        terminal.flush()


class Wait:
    """
    The lines one wait writes: one whenever what it reads changes, and one a minute if it does not.

    A wait that reports only on a change is silent exactly when something is stuck, which is when
    a reader most needs to hear from it.
    """

    def __init__(self, timeout_seconds: float):
        self.started = time.monotonic()
        self.timeout_seconds = timeout_seconds
        self._last_said = None
        self._last_state = None

    def elapsed(self) -> str:
        """How long this wait has run, against how long it may: `4m10s of 90m0s`."""
        return f"{_span(time.monotonic() - self.started)} of {_span(self.timeout_seconds)}"

    def due(self, state) -> bool:
        """Whether a line is owed for [state]: it changed, or a minute passed without one."""
        now = time.monotonic()
        owed = (
            self._last_said is None
            or state != self._last_state
            or now - self._last_said >= HEARTBEAT_SECONDS
        )
        if owed:
            self._last_said, self._last_state = now, state
        return owed


def _span(seconds: float) -> str:
    seconds = int(seconds)
    return f"{seconds // 60}m{seconds % 60}s"
