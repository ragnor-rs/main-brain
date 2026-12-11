-- Signing a person in to a client that runs off the host and so holds no shared secret.
--
-- A code is asked for through an interface that already admits the person, traded once by the
-- client for a session, and the session is what the client presents from then on. Both are kept
-- by digest and never by value, so a copy of these tables is not a copy of anybody's way in.
--
-- Nothing is deleted. A used code and an ended session are marked, as every other table here is.

CREATE TABLE sign_in_code (
    digest      text PRIMARY KEY,
    person      text        NOT NULL,
    issued_at   timestamptz NOT NULL DEFAULT now(),
    expires_at  timestamptz NOT NULL,
    redeemed_at timestamptz
);

CREATE TABLE app_session (
    digest     text PRIMARY KEY,
    person     text        NOT NULL,
    issued_at  timestamptz NOT NULL DEFAULT now(),
    expires_at timestamptz NOT NULL,
    ended_at   timestamptz
);

-- Every session of one person is ended at once when they sign out everywhere.
CREATE INDEX app_session_person ON app_session (person) WHERE ended_at IS NULL;
