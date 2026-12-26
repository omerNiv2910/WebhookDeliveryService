# flaky-receiver

A mock webhook subscriber to test your delivery service against. It is the
same receiver we use when we evaluate submissions, so please don't modify it.

## Add it to your docker-compose.yml

```yaml
services:
  receiver:
    build: ./flaky-receiver
    ports:
      - "9000:9000"
```

Inside the compose network your service reaches it at `http://receiver:9000`.
From your machine it's at `http://localhost:9000`.

## Using it

Register a subscription whose URL points at a named hook, with optional
behaviour in the query string:

```
http://receiver:9000/hook/<name>?<params>
```

| Param         | Meaning                                                                 |
|---------------|-------------------------------------------------------------------------|
| `fail_times`  | Fail the first N attempts of each event (counted per hook name + `X-Event-Id`) |
| `fail_status` | Status code for those failures (default `500`)                          |
| `retry_after` | Add a `Retry-After: <seconds>` header to failure responses              |
| `fail_rate`   | After `fail_times`, fail randomly with this probability (0–1)           |
| `delay_ms`    | Wait this long before responding                                        |
| `delay_times` | Only delay the first N attempts (default: every attempt)                |

Examples:

- `http://receiver:9000/hook/a` always succeeds immediately
- `http://receiver:9000/hook/b?fail_times=2` returns 500 twice, then 200
- `http://receiver:9000/hook/c?fail_times=1&fail_status=429&retry_after=3`
- `http://receiver:9000/hook/d?fail_status=400&fail_times=1` permanent failure
- `http://receiver:9000/hook/e?delay_ms=10000` a very slow subscriber

## Inspecting what arrived

- `GET /received?name=<name>` lists every attempt received by that hook
- `GET /received?name=<name>&event_id=<id>` lists attempts for one event
- `DELETE /received` clears everything

Each record has `event_id` (from the `X-Event-Id` header), `attempt`,
`received_at` (ms timestamp), `responded_status`, `headers` and `body`.
