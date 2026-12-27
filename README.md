# Main Brain

[![CI](https://github.com/ragnor-rs/main-brain/actions/workflows/ci.yml/badge.svg)](https://github.com/ragnor-rs/main-brain/actions/workflows/ci.yml)

[Requirements](docs/requirements.md) · [Architecture](docs/architecture.md) ·
[Decisions](docs/decisions.md) · [Evaluation](eval/README.md)

An internal AI assistant over a company's working history. It reads correspondence —
predominantly Telegram — into a local corpus, recognises business entities in it, and answers
over both through a Telegram bot (the bot and the source share only a brand). Every claim
carries its evidence; what the corpus cannot support, it says so.

## How it works

```mermaid
flowchart LR
    tg["Telegram account<br/>(read-only)"] --> ingest
    ingest --> pg[("Postgres<br/>corpus · entities · pgvector")]
    person(["A person"]) <--> api["Telegram Bot API"] <--> bot["Bot"]
    bot <--> backend
    backend <--> pg
    backend <--> emb["Embeddings sidecar<br/>(local model)"]
    backend <--> vision["Vision model<br/>(local)"]
    backend <--> claude["Claude API"]
```

*Ingestion writes the corpus; the backend reads it and calls the model
([Topology](docs/architecture.md#topology)).*

- **Capture and recognition are separate.** Records are kept as the source stated them and
  never deleted; a later pass derives contacts, clients, commitments and events from them.
- **Every derived fact points at its evidence**, a span in the corpus that cannot dangle.
- **The model is sent marks in place of people**, their addresses and numbers, and [any word that
  may be a name](docs/architecture.md#the-model-provider-is-sent-marks-in-place-of-people); the real
  ones are put back in its answer. A `/research` question goes out as typed.
- **A photograph is described by a model on the host** and is never sent to the provider.
- **The corpus stays local**; each container reaches only [named
  endpoints](docs/architecture.md#egress), and nothing is sent on the system's own authority.

## What it answers

| Command | Answers |
|---|---|
| `/status` | Where a contact, a body of work or the inbox stands, and what is owed each way |
| `/draft` | Two or three ready replies to a thread, in its register |
| `/prepare` | A brief before a call: history, open undertakings, questions to ask |
| `/research` | A question answered from the open web, every claim sourced |
| `/accounts` | Which accounts are held as one person |
| `/separate` | Parts two accounts wrongly held as one person, once confirmed |

```mermaid
sequenceDiagram
    actor P as Person
    participant B as Bot
    participant S as Backend
    participant D as Store
    participant C as Claude
    P->>B: question
    B->>S: request shape
    S->>D: thread, entities or index
    D-->>S: spans
    S->>C: question + spans
    C-->>S: answer
    S-->>B: cited answer
    B-->>P: reply
```

*A corpus question, citing the spans read. Free text is routed to a shape or to this path;
`/research` searches the open web instead.*

## Running it

Needs Docker with the memory [the budget](docs/architecture.md#operational-constraints) states, a JDK for Java 21, Telegram API keys, a bot token and a Claude API key.

```sh
cp .env.example .env     # what every service needs, documented in place
cp accounts/telegram/account.env.example accounts/telegram/main.env   # the Telegram account to read
./scripts/deploy.sh --env dev
```

The deploy starts six containers, waits for indexing and recognition, and runs the end-to-end
suite; `--eval` adds the evaluation set. Until the backfill is indexed the bot says it has
nothing to answer from.

## Gates

```sh
./gradlew detekt test          # style, the architecture suite, unit and store tests
./scripts/check-docs.sh        # assertions over the documents' subject matter
python3 .mjolnir/documents.py  # their links, tables, diagrams and forbidden names
ruff check embeddings/ e2e/ eval/ scripts/
pytest embeddings/
```

These run in CI; the end-to-end suite and the evaluation set need a live stack and run on a
deploy ([Testing strategy](docs/architecture.md#testing-strategy)).

## Evaluation scores

Rendered from the last run kept in [`eval/results.jsonl`](eval/results.jsonl); what each
reading means is in [`eval/README.md`](eval/README.md).

<!-- eval-results:start -->
The last run kept, at `cd2f226539fe` on 2026-12-25, over 41 case(s):

| Reading | Value | Taken over |
| --- | --- | --- |
| answers | 1.00 | 29 case(s) |
| citations | 1.00 | 35 case(s) |
| retrieval en | 1.00 | 6 case(s) |
| retrieval ru | 1.00 | 21 case(s) |
| recognition, missed | 0 (allowed 2) | 8 turn(s) that state one |
| recognition, invented | 0 (allowed 1) | 21 turn(s) that state none |
| cost | $5.77 | 51 call(s), 6 batch(es), 55 web search(es) |
<!-- eval-results:end -->

## Scope

A prototype running on the author's own Telegram archive.
[Scope](docs/decisions.md#scope) says what each version holds and why.

| Version | Sources ingested | Interface | State |
|---|---|---|---|
| **0.1** | Telegram | The Telegram bot | **Completed** |
| **0.2** | None | An MCP server over the corpus and its entities, and a mobile app | **In progress** |
| **1.0** | LinkedIn, Email, call recordings via Plaud | HubSpot Contact | Later |
| **2.0** | Google Drive, Excel, ClickUp | None | Later |
| **3.0** | WhatsApp | Outbound messaging, over Telegram | Later |

Beside its two interfaces, version 0.2 reads the Telegram corpus better: answers correct in
Russian and readable as rendered, messages that record what they carried, conversation
membership, a favour told apart from a work commitment, secrets withheld, and bounded
containers.

Defect reports naming what it read and answered are welcome; feature contributions are not.

## Built with

Kotlin, Ktor, Gradle, Postgres with pgvector and Flyway, Docker Compose, Konsist,
Testcontainers, Python for embeddings and tests, and the Claude API. What was [deliberately not
chosen](docs/architecture.md#deliberately-not-chosen) is recorded with its reason.

## Documentation

| Document | Contents |
|---|---|
| [`docs/requirements.md`](docs/requirements.md) | What the system must do, and how it is measured |
| [`docs/architecture.md`](docs/architecture.md) | Its shape, the seams not to bypass, its technology |
| [`docs/process.md`](docs/process.md) | How work is tracked, built, reviewed and shipped |
| [`docs/decisions.md`](docs/decisions.md) | What is settled, what is open, what could go wrong |

## Licence

MIT — see [`LICENSE`](LICENSE).

The build fetches two dictionaries of the [LanguageTool](https://languagetool.org) project,
`org.languagetool:language-ru` and `org.languagetool:english-pos-dict`, unmodified and under the
LGPL 2.1. Nothing of them is in this repository, but a built backend or ingest jar, and an image of
either, holds them: whoever passes one on includes that licence. Another version is used by changing it
in [`gradle/libs.versions.toml`](gradle/libs.versions.toml) and building again.
