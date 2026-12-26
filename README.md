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
