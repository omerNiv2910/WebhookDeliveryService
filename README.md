# WebhookDeliveryService

## How to run

You need [Git](https://git-scm.com/downloads) and [Docker](https://docs.docker.com/get-docker/) with Compose. The commands in this section are the same in PowerShell on Windows and in Bash, except where noted.

Clone the repository:

```
git clone https://github.com/omerNiv2910/WebhookDeliveryService.git
cd WebhookDeliveryService
```

Then start everything. Run this and all later commands from that folder:

```
docker compose up --build
```

This terminal now shows the logs, so leave it open. To check that the service is ready, open a second terminal and run this in PowerShell:

```
curl.exe http://localhost:8080/health
```

In Bash, use `curl` instead of `curl.exe`. Once the service is ready, the answer is `{"status":"ok"}`.

The service listens on http://localhost:8080. A mock subscriber, the [receiver](flaky-receiver/README.md), listens on http://localhost:9000. From inside the service its address is `http://receiver:9000`, so use that in subscription URLs.

To stop everything, press Ctrl+C in the first terminal, then run:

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

## Running the tests

This way needs only Docker:

1. Open a new terminal (PowerShell on Windows, or Bash).
2. Go to the project folder, the one that contains `docker-compose.yml`. Replace the path with where you cloned the repository:

   ```
   cd "path/to/WebhookDeliveryService"
   ```

   If a later command says "no configuration file provided: not found", the terminal is in the wrong folder.
3. Run the tests:

   ```
   docker compose run --rm --build tests
   ```

   This builds the test image, starts the test database and runs the tests. The first run can take a few minutes.
4. Check the result near the end of the output. `BUILD SUCCESS` means that all tests passed; `BUILD FAILURE` means that something failed.
5. Stop the test database, which keeps running after the tests:

   ```
   docker compose --profile tests down
   ```

   This also stops the service if it is running; the service's data is kept. A plain `docker compose down` does not stop the test database, and may print "Resource is still in use", which is harmless.

With JDK 21 on your machine, you can also run the tests directly, from the same folder:

```
docker compose up -d --wait postgres-test
./mvnw test
```

On Windows, use `.\mvnw.cmd test`. This also leaves the test database running, so stop it as in step 5.

## System design

![System design diagram of the webhook delivery service](docs/system-design.png)

### How events flow

1. `POST /events` writes the event to the Kafka topic `events`. The event is accepted (202) only once Kafka confirms the write. Otherwise the caller gets a 503 and can safely resend it with the same id.
2. `EventsListener` reads the event from the queue and saves it in PostgreSQL with one `pending` delivery for each subscriber registered for its type, in one transaction. An id that is already saved is ignored.
3. `DeliveryWorker` claims all due deliveries and sends each on its own virtual thread, so a slow subscriber does not hold up the others.
4. `WebhookSender` makes one attempt, `RetryPolicy` decides what the result means, and `DeliveryWorker` saves the outcome in PostgreSQL.

An event that is not a valid event goes straight to the dead-letter topic `events-dlt`, which nothing reads automatically. After any other error, saving is tried up to `MAX_ATTEMPTS` times in total before the event goes there too. The exception is a failed database connection: the event then stays in `events` and the listener keeps trying.

### Where state lives

- **Kafka:** accepted events, the listener's position in the topic, and dead letters topic (queue). The position moves past an event only once it is saved or in `events-dlt`.
- **PostgreSQL:** subscriptions, events and deliveries, with each delivery's status, attempts, last error and next attempt time.

If the service is killed before saving an event, it reads the event again after a restart. Claiming a delivery moves its next attempt time ahead by `DELIVERY_TIMEOUT_MS` plus 5 seconds (10 seconds by default). If the service is killed during an attempt, the claim expires and the delivery is sent again. A subscriber can therefore receive an event twice, and the interrupted attempt is not counted.

### How retries are scheduled

- **2xx:** delivered.
- **5xx, timeout or connection error:** retried with exponential backoff. An attempt times out after `DELIVERY_TIMEOUT_MS` (default 5000).
- **429:** retried after the number of seconds in its `Retry-After` header. If the header is missing or is not a number of seconds, the normal backoff is used.
- **Anything else**, including redirects: failed, with no retry.

Regarding the backoff: the first retry waits `RETRY_BASE_DELAY_MS` (default 1000), and the wait doubles each time: 1, 2, 4, then 8 seconds. After `MAX_ATTEMPTS` (default 5, including the first), the delivery is marked `failed`.

The next attempt time is stored in `deliveries.next_attempt_at`, so retries survive a restart. The worker sleeps until the earliest one, for at most 5 seconds. A PostgreSQL notification wakes it sooner when a new event or an outcome is saved.

## Trade-offs

- **Kafka in front of PostgreSQL.** Accepting an event does not touch the database, so events are still accepted while it is down. The cost is one more system to run, and an accepted event is not visible in PostgreSQL at once, so `GET /events/{id}/deliveries` waits up to about 2 seconds for it, then returns 404.
- **PostgreSQL as the delivery queue.** Status and retry time are in one row and updated together, and any delay is possible, which `Retry-After` needs. The cost is several database statements for every attempt.
- **Claims that expire.** No lock or transaction stays open during an HTTP call, and a crash needs no special recovery. The cost is a wait before interrupted deliveries continue, and possible duplicates.
- **No limit on parallel requests.** Slow subscribers do not use up a shared pool of senders. The cost is that a large backlog is loaded into memory and sent all at once, which can overload the service or a subscriber.
- **Exact backoff, without jitter.** Retry times are predictable, but deliveries that fail together are retried together.

With more time, I would:

1. Add a way to resend events from `events-dlt` and deliveries marked `failed`.
2. Limit parallel requests per subscriber, claim in batches and add write to the db in batches to reduce overload.
3. Really kill the service during a delivery in a test; the current test only simulates the crash.
4. Delete finished events and their deliveries after a set time. An id sent again after that would count as new.
5. Deliver events to each subscriber in the order they were received, even with retries. An event being retried would then hold back that subscriber's later events.
6. Make it safe to run two instances of `app` at the same time. Claiming deliveries is already designed for it, but it has not been tested with two instances running.
7. I would have worked more organized with git issues.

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
