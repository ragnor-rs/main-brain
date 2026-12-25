CREATE TABLE conversation_member (
    conversation_id  bigint      NOT NULL REFERENCES conversation (id),
    person_source    text        NOT NULL,
    person_native_id text        NOT NULL,
    account          text        NOT NULL,
    first_seen_at    timestamptz NOT NULL DEFAULT now(),
    last_seen_at     timestamptz NOT NULL DEFAULT now(),
    ended_at         timestamptz,
    PRIMARY KEY (conversation_id, person_source, person_native_id, account, first_seen_at)
);

CREATE UNIQUE INDEX conversation_member_open
    ON conversation_member (conversation_id, person_source, person_native_id, account)
    WHERE ended_at IS NULL;

CREATE INDEX conversation_member_by_person ON conversation_member (person_source, person_native_id);

CREATE TABLE conversation_size (
    conversation_id bigint      NOT NULL REFERENCES conversation (id),
    account         text        NOT NULL,
    people          integer     NOT NULL CHECK (people >= 0),
    seen_at         timestamptz NOT NULL DEFAULT now(),
    PRIMARY KEY (conversation_id, account)
);
