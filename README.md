# WebhookDeliveryService

## Running

The only requirement is [Docker](https://docs.docker.com/get-docker/) with Compose. Java, Maven and Spring are not needed on your machine.

```
docker compose up --build
```

The service listens on http://localhost:8080, and `GET /health` returns 200 once it is ready. A mock subscriber, the [receiver](flaky-receiver/README.md), listens on http://localhost:9000. From inside the service its address is `http://receiver:9000`, so use that in subscription URLs.

Keep `--build` after a code change: without it, Docker starts the old version. The first build downloads its dependencies, so it needs an internet connection and takes longer than later ones.

To stop it, press Ctrl+C, then run:

```
docker compose down
```

Data is kept between runs. To delete it as well, run `docker compose down -v`.

## Configuration

| Variable | Default | Meaning |
| --- | --- | --- |
| `RETRY_BASE_DELAY_MS` | `1000` | Wait before the first retry; doubles each time |
| `DELIVERY_TIMEOUT_MS` | `5000` | Timeout for one delivery attempt |
| `MAX_ATTEMPTS` | `5` | Total attempts, including the first |

## Verifying deliveries

To have deliveries signed, add a `secret` when registering: 16 to 255 visible ASCII characters without spaces.

```json
{ "url": "http://receiver:9000/hook/a", "event_types": ["order.created"], "secret": "test-secret-0123456789" }
```

Every delivery to that subscription then has the header `X-Webhook-Signature: sha256=<64 lowercase hex characters>`. Without a `secret`, deliveries are not signed. Use a different random secret for each subscription, for example from `openssl rand -hex 32`.

To verify a delivery:

1. Reject it if the header is missing.
2. Join the `X-Event-Id` value, one newline (byte `0x0A`) and the raw request body. Do not parse the body and write it again, because that can change its bytes.
3. Compute the HMAC-SHA256 of the result. The key is the secret's text as it is, not decoded from hex or base64.
4. Compare `sha256=` and the result in lowercase hex with the header, in constant time. Reject the delivery if they differ.
5. Ignore event ids you have already processed. An event can arrive more than once, and an old request stays valid because the signature has no timestamp.

To check your code: the secret above, event id `evt_123` and body `{"any":"json"}` give `sha256=7a7b0575008bf6dd648d3cf9394597d404ca5739e8d5a164533d5f99abed8b76`.

A `4xx` answer other than `429` marks the delivery as failed for good, so check your secret before rejecting real deliveries.

The assignment does not say how to sign, so the header, the signed content and the length limits are our choices.

## Running the tests

This needs only Docker:

```
docker compose run --rm --build tests
```

Keep `--build` after a code change, as above. Each run downloads the few test dependencies that are not in the image, so it needs an internet connection.

With JDK 21 on your machine, you can also run the tests directly:

```
docker compose up -d --wait postgres-test
./mvnw test
```

On Windows, use `.\mvnw.cmd test`.

Both ways leave the test database running. To stop it, run:

```
docker compose --profile tests down
```

This also stops the service if it is running; the service's data is kept. A plain `docker compose down` does not stop the test database, and may print "Resource is still in use", which is harmless.

## System design

![System design diagram of the webhook delivery service](docs/system-design.png)

### How events flow

1. `POST /events` writes the event to the Kafka topic `events`. The event is accepted (202) only once Kafka confirms the write. Otherwise the caller gets a 503 and can safely resend it with the same id.
2. `EventsListener` reads the event and saves it in PostgreSQL with one `pending` delivery for each subscriber registered for its type, in one transaction. An id that is already saved is ignored.
3. `DeliveryWorker` claims all due deliveries and sends each on its own virtual thread, so a slow subscriber does not hold up the others.
4. `WebhookSender` makes one attempt, `RetryPolicy` decides what the result means, and `DeliveryWorker` saves the outcome in PostgreSQL.

A message that is not a valid event goes straight to the dead-letter topic `events-dlt`, which nothing reads automatically. After any other error, saving is tried up to `MAX_ATTEMPTS` times in total before the event goes there too. The exception is a failed database connection: the event then stays in `events` and the listener keeps trying.

### Where state lives

- **Kafka:** accepted events, the listener's position in the topic, and dead letters topic (queue). The position moves past an event only once it is saved or in `events-dlt`.
- **PostgreSQL:** subscriptions, events and deliveries, with each delivery's status, attempts, last error and next attempt time.

If the service is killed before saving an event, it reads the event again after a restart. Claiming a delivery moves its next attempt time ahead by `DELIVERY_TIMEOUT_MS` plus 5 seconds (10 seconds by default). If the service is killed during an attempt, the claim expires and the delivery is sent again. A subscriber can therefore receive an event twice, and the interrupted attempt is not counted.

### How retries are scheduled

- **2xx:** delivered.
- **5xx, 429, timeout or connection error:** retried. An attempt times out after `DELIVERY_TIMEOUT_MS` (default 5000).
- **Anything else**, including redirects: failed, with no retry.

The first retry waits `RETRY_BASE_DELAY_MS` (default 1000), and the wait doubles each time: 1, 2, 4, then 8 seconds. A 429 with `Retry-After` in seconds waits that long instead. After `MAX_ATTEMPTS` (default 5, including the first), the delivery is marked `failed`.

The next attempt time is stored in `deliveries.next_attempt_at`, so retries survive a restart. The worker sleeps until the earliest one, for at most 5 seconds. A PostgreSQL notification wakes it sooner when a new event or an outcome is saved.

## Trade-offs

- **Kafka in front of PostgreSQL.** Accepting an event does not touch the database, so events are still accepted while it is down. The cost is one more system to run, and an accepted event is not visible in PostgreSQL at once, so `GET /events/{id}/deliveries` waits up to about 2 seconds for it, then returns 404.
- **PostgreSQL as the delivery queue.** Status and retry time are in one row and updated together, and any delay is possible, which `Retry-After` needs. The cost is several database statements for every attempt.
- **Claims that expire.** No lock or transaction stays open during an HTTP call, and a crash needs no special recovery. The cost is a wait before interrupted deliveries continue, and possible duplicates.
- **No limit on parallel requests.** Slow subscribers do not use up a shared pool of senders. The cost is that a large backlog is loaded into memory and sent all at once, which can overload the service or a subscriber.
- **Exact backoff, without jitter.** Retry times are predictable, but deliveries that fail together are retried together.

With more time, I would:

1. Add a way to resend events from `events-dlt` and deliveries marked `failed`.
2. Limit parallel requests per subscriber, claim in batches and add small jitter.
3. Really kill the service during a delivery in a test; the current test only simulates the crash.
4. Delete finished events and their deliveries after a set time. An id sent again after that would count as new.
5. Deliver events to each subscriber in the order they were received, even with retries. An event being retried would then hold back that subscriber's later events.
6. Make it safe to run two instances of `app` at the same time. Claiming deliveries is already designed for it, but it has not been tested with two instances running.

## Known limitations

- The wait after attempt *n* is `RETRY_BASE_DELAY_MS × 2^(n−1)`, so all the waits together add up to `RETRY_BASE_DELAY_MS × (2^(MAX_ATTEMPTS−1) − 1)`. A subscriber that is down for longer than its retries last misses the event, because `failed` is final.
- An event in `events-dlt` was accepted but is not delivered, and its status request returns 404. To be delivered, it must be restreamed manually to the regular `events` topic.
- Crashes can lead to more than `MAX_ATTEMPTS` requests, because interrupted attempts are not counted.
- Subscribers are matched when the event is saved, so one that registers just after the 202 may also receive it.
- Events may reach a subscriber out of order.
- Events and deliveries are never deleted, so the database keeps growing.
- Signing is optional and unknown fields are ignored, so a misspelt `secret` is accepted and nothing is signed. Check that the first delivery has the `X-Webhook-Signature` header.
- A secret cannot be changed or added later: registering again creates a second subscription, and the first keeps delivering.
- Secrets are stored unencrypted, and `POST /subscriptions` receives them over plain HTTP.
- Older versions of the service ignore `secret` and send unsigned deliveries, so stop them before registering secrets.

## Where I used AI tools

I used [Claude Code](https://claude.com/claude-code) for planning, code, tests, debugging and reviews.

It is set up as a team of agents, defined in [`.claude/agents`](.claude/agents):

- **`orchestrator`:** the only one I talk to. It delegates the work and presents each feature's plan for my approval before any code is written.
- **`planner`:** designs each feature.
- **`implementer`:** writes the production code.
- **`tester`:** writes and runs the tests.
- **`debugger`:** finds the cause of failures and fixes them.
- **`standards`:** reviews plans and code for readability and consistency.
