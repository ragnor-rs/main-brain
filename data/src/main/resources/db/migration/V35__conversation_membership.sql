-- Who is in a conversation, as the source gave it, apart from who has written in it.
--
-- Corpus, like the tables in `V1`: what a source said, with nothing derived. Nothing here is
-- removed either. A person the source stops listing is recorded as having left, and one who comes
-- back starts a second period beside the first.
--
-- Kept per account, because what each account can see of one group is not the same. One account's
-- list says nothing about what another's would, so it ends only the periods it recorded itself.
CREATE TABLE conversation_member (
    conversation_id  bigint      NOT NULL REFERENCES conversation (id),
    -- The source's own identifier pair and not a foreign key, as with a message's author: a
    -- person may be listed before their profile has been read.
    person_source    text        NOT NULL,
    person_native_id text        NOT NULL,
    account          text        NOT NULL,
    first_seen_at    timestamptz NOT NULL DEFAULT now(),
    last_seen_at     timestamptz NOT NULL DEFAULT now(),
    -- When a whole list first came back without them. Null while they are in the conversation as
    -- far as this account last saw.
    ended_at         timestamptz,
    PRIMARY KEY (conversation_id, person_source, person_native_id, account, first_seen_at)
);

-- One open period per person, conversation and account, which is what a repeated list advances
-- rather than adding to.
CREATE UNIQUE INDEX conversation_member_open
    ON conversation_member (conversation_id, person_source, person_native_id, account)
    WHERE ended_at IS NULL;

-- From a person to the conversations they are in, which is how a question about them reads it.
CREATE INDEX conversation_member_by_person ON conversation_member (person_source, person_native_id);

-- How many people a conversation holds, as the source stated it.
--
-- Its own table rather than a count of the rows above, because a source gives the number for
-- conversations it will not list, and for ones too large for this build to list.
CREATE TABLE conversation_size (
    conversation_id bigint      NOT NULL REFERENCES conversation (id),
    account         text        NOT NULL,
    people          integer     NOT NULL CHECK (people >= 0),
    seen_at         timestamptz NOT NULL DEFAULT now(),
    PRIMARY KEY (conversation_id, account)
);
