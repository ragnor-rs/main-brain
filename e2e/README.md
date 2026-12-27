# End-to-end tests

These drive a **real Telegram user account** against the **dev stack** — this machine. There is no
mock layer and there cannot be one: the Bot API can only act as the bot side of a
conversation, so the human side has to be an actual user session. That is also why this suite
is Python beside a Kotlin codebase — the client libraries for a user account live here.

Telegram is both a source and an interface in this system, so one session does double duty. It
**plants** a message for ingestion to find, and it **asks the assistant** about it afterwards.
That closed loop — plant, wait for ingestion, ask, check the answer cites the planted record —
is what the suite exists for, and it spans every component at once: source adapter, corpus,
index, retrieval, the answer path, citation checking, and the bot's rendering. No other kind
of test reaches it.

## Mostly not in CI, and never against production

Two separate rules.

**Not CI, for everything that needs the world.** Those cases need a live stack, a real Telegram
account and a model credential. CI runs without credentials of any kind, which is a rule worth more
than the coverage would be. The hermetic tiers — style, architecture, unit, store integration — run
there instead.

**What is left of this tree does run there, selected by marker.** Everything reaching the world
declares `telegram`, `stack` or `corpus`, and CI runs what declares none: the readers in
`reading.py`, which find a fact the store holds inside prose the model wrote, with
`test_reading.py` driving each of them through a passage that has the property and one that breaks
it; the guard that every case needing the world says so; and the catalogue cases that were always
hermetic. None of them touches anything, and an assertion nobody has seen fail is not known to
work — so a calibration running only where somebody deploys would be one nobody re-runs. A case
that later grows a dependency on the world drops out of that step by declaring the marker, which
is why the selection is by marker and not by file name.

**Not production.** `MB_E2E_TARGET` has no default and accepts only `dev`.
Production holds the live corpus and the logged-in ingest session; this suite writes real
messages into a real account for ingestion to pick up, and a Telegram account does not roll
back the way a database does. One typo is not an acceptable distance from that.

## Setup

1. Install the pinned client:

   ```bash
   pip install -r e2e/requirements.txt
   ```

2. Create an application at <https://my.telegram.org/apps> for an `api_id` and `api_hash`.

3. Mint a session string, once — Telegram rate-limits repeated logins:

   ```bash
   export MB_E2E_API_ID=... MB_E2E_API_HASH=...
   python3 e2e/login.py
   ```

4. Copy `e2e/.env.local.example` to `e2e/.env.local` and fill it in. That file is git-ignored,
   and `config.py` is the only thing that reads it, so credentials need not pass through a
   shell or a chat. Anything already set in the environment wins over the file.

**`MB_E2E_SESSION` is a logged-in account, not a password.** Possession of the string is
possession of the account — the same rule as a session file. Use an account you are willing to
have a test suite write to.

**`MB_E2E_SUBJECT` is a name and not a credential, and it is in that file for a different
reason.** Three of the request shapes are asked about somebody, so each needs a name the corpus
holds; a name it does not know is answered — correctly — with the reply that says the subject
could not be established, which tests nothing about the shape. It is configured rather than
written into a test because every name in this corpus belongs to a real person or organisation
and this repository is not private. Unset, the cases that need it skip and say so.

**Set it to a contact and not to the name of a conversation.** The call-preparation shape accepts
a contact and nothing else, and the drafting shape a contact or a client named by its whole label,
so a group's name is answered by them with the reply that offers that conversation's participants
as candidates — a short reply carrying no assertion, which fails the cases on their fixture rather
than on the stack. A group that is a client and is named whole is drafted for as itself, and still
fails the other two. The shape answering where things stand accepts a conversation as well, so a group name
makes that one case pass beside two that cannot. A counterpart with history answers all three.

**Pick the one whose material can tell a right answer from a wrong one.** Two of the cases hold
what was delivered to what the store places on the subject — that the parties are named, and that
the brief leads with what fell due. Both stand down, by name in the run's own output, on a
counterpart whose undertakings carry no deadline in the past or no party at all: every order of
them is then correct and a brief naming nobody is the right answer. So the material decides how
much the tier can say, and the right subject is the counterpart whose threads hold the most
undertakings that are **past their deadline with nothing recorded against them**, ideally at
two different distances past — which is what makes the order readable. The store answers that in
one query; `store.py` is the shape of it.

## Running

A full dev deploy (`./scripts/deploy.sh --env dev`, which the deploy role runs) runs this after
bringing the stack up and waiting for the index pass to catch up. When it has not caught up, the deploy runs everything here except the tests marked `corpus` —
the ones that need material to answer from, each of which could then only have failed for want of
it. It then waits for recognition, and when that has not caught up — or sweeps too seldom for the
wait to see it, which `RECOGNITION_SECONDS_BETWEEN_SWEEPS` decides — it leaves out the tests marked
`derived`, the ones answered from what recognition derived rather than from the index. By hand:

```bash
MB_E2E_TARGET=dev python3 -m pytest e2e/ -v
```

That needs a stack that is still up. The main checkout's stays up after its deploy, so that is
where it is run by hand. A full deploy from a working tree brings its stack down when it ends and
starts the main checkout's again, and a selective deploy from a tree is refused while the main
checkout's stack is up, so a tree's own stack is run against through the try-it target:
`./scripts/deploy.sh --env dev --try`, which the toolkit's try-it start runs, stops the main
checkout's stack, says whether the index had caught up and returns with the tree's stack up, and
the tree's teardown, `scripts/stack.sh down`, brings that stack down with its volumes kept and
starts the main checkout's containers again. A teardown that cannot bring the tree's stack down
keeps the main checkout's stopped and prints the command that starts it.

Without a configured account the Telegram checks **skip, naming what is missing**. The stack
checks still run. An unrun check is never reported as a passing one.

## What it covers today

| File | Property |
|---|---|
| `test_stack.py` | all six Compose services are running, and an absent one is named |
| `test_session.py` | the user session is authorized and belongs to a real account |
| `test_answer.py` | the parts compose: a question naming nobody is answered from the corpus, with cited assertions, and not from the catalogue |
| `test_rendered.py` | what each commanded shape puts in front of a reader — a draft that can be sent as written, findings present where they are read, a brief that names the parties and leads with what fell due, and a researched answer that arrives at all and carries its web sources in the prose, each a name that opens its address |
| `test_commands.py` | the interface's own furniture, as delivered rather than as worded: the command list arrives whole and as one message, a command that does not exist is answered from the catalogue rather than composed, and the formatting the bundle asked for survived the platform's parse. It declares no `corpus` marker, so it needs no indexed material and runs on a cold deploy, costing round trips rather than a model call |
| `test_accounts.py` | the accounts held as one human: `/accounts` lists each one the store joins under the configured subject by a username or number of its own, `/separate` refuses one account named twice, and an unconfirmed `/separate` shows the two groups and the confirming command — with the store's links and separations the same before and after. It makes no model call |
| `test_sign_in.py` | signing in to the app as the app does it: the code `/login` delivers is taken once at the port the backend publishes for the app, the session it buys opens a route, and signing out in the app or `/logout` in the bot closes it; and that listener admits nothing that carries no session. It declares no `corpus` marker and makes no model call |
| `test_reading.py` | that each reader behind those assertions can tell the property held from the property broken, and that every case needing the world declares a marker — hermetic, as are the catalogue cases in `test_answer.py`, and those are what CI runs of this tree |
| `test_passes.py` | that the deploy's reading of recognition's sweeps tells a pass that has caught up from one that owes work, one the allowance stopped and one that has said nothing — hermetic, and what decides whether a deploy asks the cases marked `derived` |

The first two are shallow, and deliberately so. They cover the failures that otherwise waste the
most time: a container that exited at boot, and a session string that was revoked. Each of those
surfaces later as something else's defect.

`test_answer.py` and `test_rendered.py` are the only checks on the composition. The frontend
depends on the wire contract alone, so what the backend emits and what a reader is shown meet
nowhere but in a running stack — and a defect living exactly there is invisible to every other
tier. `conversation.py` holds what they share, including the one reader of the bot's catalogue: a
case that listed the status lines it knew about would pass over the one it had not heard of, which
is how a reply that answers nothing reads as an answer.

**What a case here may assert on, and why it reads the store.** A floor on length and a marker
somewhere in the reply are satisfied by any long, cited answer, including one that got every
decision the shape makes wrong — so the cases that read an answer somebody *reads* also hold it to
the material. What the shapes decide is composed in the model's own words, and the one thing that
does not vary is what they were given: a name is the store's name and a deadline is the store's
date. `store.py` reads those in one query and `reading.py` finds them in the delivered prose. The
answer is still observed from outside, the way a person reads it; only the expectation comes from
the store.

## What arrives with the rest of the build

**No case for a reader answered in their own language.** The bot answers in the language the
platform reports for the sender, which is the one the account's Telegram app is set to: a
client connecting with another language was measured not to change it. So a case could only
drive another language by switching the language of the account this suite drives, and that
is the account's owner's setting, not the suite's. What it would assert is held elsewhere —
`CatalogueTest` and `OutcomeRendererTest` in `:bot` hold the English bundle, the tag resolving
to it and the fallback, and a person checks the language through a real client. The same
measurement is why the suite needs the account it drives set to Russian: every case reads the
Russian bundle, and set to English they fail on English text. A person checking the bot by hand
does it outside a suite run — the account, the chat and the bot are the suite's for the length
of one.

**The closed loop.** Planting a message for ingestion to find and then asking about it is what
makes a check deterministic. Until then a case cannot assert a particular fact reached the reader,
only that what did reach them is consistent with what the store holds — which is why the cases
above read the store for their expectation and say so in the run's output where the material
cannot discriminate. That needs a cursor so a check can say *after this point*, and waiting for an absence
as well as a presence.

**Picking an alternative, once there is anything to pick.** A menu of drafts arrives as a prompt
and then one message per alternative, and the prompt asks the reader to copy one and send it
themselves — so there is no selection to drive and the cases read the alternatives as they arrive.
A driver for buttons belongs with whatever first renders one.

**No case makes a separation.** `test_accounts.py` stops at what `/separate` shows. Nothing reverses a
separation, the accounts in the store are real, and this suite cannot plant invented ones without the
closed loop above. What a confirmed one does is held in-process: that the pair named is the one
recorded, and that nothing else in the store changes, by `RecognitionStoreTest`; that a
re-derivation leaves the two apart, by `ReconcilerTest` and `RecognitionStoreTest`; and that each
account is then read alone, by `RetrievalStoreTest`.

**No case for a draft addressed to a client.** The drafting case asks about the one subject this
suite is configured with, which is a contact, so a client named for a draft is not driven through
the bot. What decides it is resolution, held in-process by `DraftShapeTest` (a client named whole
is drafted for as itself, and nothing steps into its people) and by `ScopeResolverTest` (a client
the name only begins is still stepped into). What such a draft says is read by no tier: the
evaluation set's drafting cases name people and direct conversations, and its pinned corpus holds
no client a drafting case names. A case here arrives with a second configured subject that is a
client.

**No case for a comment.** Nothing a reader sees moves when only a comment in the bot does, so
there is no behaviour for a case to observe, and none arrives for it.

**No case for the backend's read routes.** The corpus, entity and index reads are for a model
client, through the MCP server version 0.2 adds, and nothing this suite drives calls them: the bot
never does, so no message a reader is shown moves with them. Their behaviour is held in-process by
`ReadsTest` and the store's half by `DirectoryStoreTest`; the case that reads them through a
running stack arrives with that server.

**No case for a stretch conducted in attachments.** A captionless attachment that is not a described photograph reaches a reader
only through an answer over its conversation, and what makes that observable from outside is a
conversation known to hold such a stretch — material this suite cannot plant without the closed
loop above, and cannot count on finding while the serving corpus records no kind until a re-read of
the source fills it in. The kind on the record, the turn it becomes and the conversation's share
are held in-process by `CorpusStoreTest`, `RetrievalStoreTest`, `CorpusReadsTest` and `ReadsTest`,
and the reading on a running stack is held on the item as a criterion for the dev target, which a
person records.

**No case for the word saying whether a finding is owed or happened.** What the bot renders for an
assertion's kind is a function of the wire alone, held in-process by `OutcomeRendererTest`; the
claim reading the tag and the wire carrying it are held by `ReplyTest` and `ApiTest`. What is left
is whether the model tags a given finding at all, which is a rate rather than a property: one case
over the configured subject would read it as a pass on one run and a flake on the next, and would
fail outright on a subject the store holds no commitment or event for. No tier scores that rate:
the reading on a running stack is held on the item as a criterion for the dev target, which a
person records.

**No case for a free-text answer reading past its first search.** `test_answer.py` asks a question
naming nobody, and the exchange that answers it is the one that may read further, so the
composition is covered where the first search answers. Whether the model then asks for a read is
its own decision question by question, and whether a bound stops it depends on what the day has
spent — so a case could assert neither from outside without planting material that only a second
lookup reaches, which is the closed loop above. Until then the rounds, the bounds and what the
model is told when one bites are held in-process by `ReadLoopTest`, the reads themselves by
`CorpusReadsTest`, and whether an aggregate and a follow-up are answered at all by the evaluation
set's own cases.

**No case here observes the derived passes' state line, though this tree reads it.** The backend's
`pass-state` line says where each stage of a sweep ended. It has two readers: the evaluation set's
corpus wait, which holds its cases until every recognition stage has caught up, and `passes.py`
here, through which a deploy decides whether to ask the cases marked `derived`. Nothing a reader
of the bot is shown moves with the line, so no case observes it from outside; `PassStateTest` pins
the form the backend writes, and `test_passes.py` holds this tree's reading of it.

**No case for a streamed answer yet.** `POST /answer/stream` has no reader on the bot, which asks
for whole answers, so nothing a reader of the bot is shown moves with it and this suite has nothing
to observe. Its case arrives with the mobile app, the first interface that shows an answer while it
is written. Until then `ApiTest` holds the route in-process.

**No case for what a container may take.** A memory or CPU limit, a heap fraction and a log
rotation move nothing a reader of the bot is shown while they hold, so no case observes them from
outside. What they change when they bite is a container killed or restarted, and `test_stack.py`
already names a service that is not running. That every service declares its bounds is held by
`scripts/check-compose.py`, which CI runs; what each container reports against its limit is read
on the deploy.

**No case for whether the command list reads at a glance.** `test_commands.py` already drives the
list as delivered — whole, as one message, with the commands the bundle emphasises still emphasised
after the platform's parse — and does so against whatever the bundle currently says, so a rewording
of the list is covered by the cases it already has. What a rewording changes beyond that is whether
a reader can scan it, which no assertion over delivered text can judge. Which commands and subject
kinds it names, and that nothing but a command is emphasised, are held in-process by
`HelpTextTest`; how it reads in a real client is held on the item as a criterion for the dev target,
which a person records.

**No case for a change to a unit test alone.** A change that touches only a test under `src/test`
moves nothing a reader of the bot is shown, so this suite has nothing to observe; the test it
touches is the check, and CI runs it.

**No case for whether people are named correctly in an answer.** The model writes marks and the
backend puts the names back, so every case that asks about somebody covers the composition: a name
that was lost fails there. Whether a name stands in the case its sentence needs is grammar, which an
assertion could judge only with a fixed name in the material, and this suite holds none. How a mark is
restored is held in-process by `MarksTest`, how a name declines by `RussianTest`, and that
nothing sent holds a name by `PrivateProviderTest` and `PrivateAnswerTest`.

**No case for whether an answer corrects itself in front of the reader.** The model does it in about
one reply in a hundred, so a case could only pass by not meeting it. The days the request prints
around the present are held by `StagesTest`, and that a reply carrying a correction is asked for once
more and never lost by `RunnerTest`; the rate over real replies is read on a running stack for the
item.

**No case for a secret withheld from an answer.** It would need a message holding one, which this
suite cannot plant without the closed loop above, and a real one is not a thing to go looking for.
What counts as a secret, and what only looks like one, are held in-process by `SecretsTest`; that the
stored message stays whole while every read of it is masked by `RetrievalStoreTest`; and that no
request to the model provider carries one by `ClaudeProviderTest`. Every case here still reads an
answer composed from the masked text.

**No case for a finding a later reading no longer makes.** What moves is that an answer stops
carrying a commitment or an event once recognition's version has moved and its messages have been
read again without it. A case would have to move the version of a running stack between two
questions and wait out a re-derivation it pays for, which this suite does neither of. That every
read leaves such a row out, and that one found again comes back as itself, is held against the
store by `RetirementStoreTest`; that each way of settling a message asks for it, by
`InferrerTest`; and the count in the sweep's line, by `InferenceLineTest`.

**No case for where a long answer is cut.** Whether a reply runs past the platform's limit, and
whether a list's lead-in falls at the cut, is the model's wording on the day, so a case would pass on
most runs without meeting either. That a lead-in and a heading each stay with what they introduce is
held in-process by `SplittingTest`, and over a composed reply cut at many lengths by `LongReplyTest`.

**No case for a source read through several accounts.** The stack it drives reads the accounts its
machine is configured with, and a second one takes a person's registration and sign-in. That two are
read into one corpus and that one failing or waiting holds up no other are held by
`AccountReadingsTest`; which identifiers carry the account, by `RecordsTest`; and that state and
progress are kept per account, by `IngestStateStoreTest` and `BackfillPlanStoreTest`.

**No case for who is in a conversation.** The number `/corpus/conversation` carries beside a thread and
the threads a person reaches without having written in them depend on who the platform lists in the
chats of the account the suite reads, and nothing planted there could be told from what was there
already. What a list, a number without one and a second account each record is held against the
store by `MembershipStoreTest`; which threads a person reaches and in what order, by
`RetrievalStoreTest`; that the number is on the wire, by `ReadsTest`; and that a draft answers no
room its counterpart only sits in, by `DraftShapeTest`.

**No case for what a picture shows.** A deploy waits for the index and for recognition and not for the
vision model, which fetches gigabytes on a first start and reads a backlog for as long as it takes, so a
planted picture may be undescribed when the case asks. That a photograph is handed over with its
message is held by `TelegramSourceTest`; what is kept, owed and charged, by `PictureStoreTest`; the
order a reading is written in, by `DescriberTest`; that a model is given it apart from the caption, by
`CorpusReadsTest`; and that a claim resting on one says so, by `ApiTest` and `OutcomeRendererTest`.

**No case for whether a status reply addresses its reader throughout.** The model named the reader in
about one reply in ten before the material marked them, and does so more rarely since, so a case
over the configured subject would pass on most runs whether or not the property held. That the
material marks the reader as a sender and as a party to a finding, and that the instruction asks for
the second person in every line, are held in-process by `StatusShapeTest`, and which parties are the
reader by `RetrievalStoreTest`. Nothing marks their name inside a message or a finding's own words;
whether the model follows the instruction there is a rate, read over real replies on a running stack
for the item.
