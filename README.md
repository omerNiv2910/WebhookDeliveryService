# WebhookDeliveryService

## Running

The only requirement is [Docker](https://docs.docker.com/get-docker/) with Compose. Java, Maven and Spring are not needed on your machine.

```
docker compose up --build
```

The service listens on http://localhost:8080. The first build downloads its dependencies, so it needs an internet connection and takes longer than later ones.

To stop it, press Ctrl+C, then run:

```
docker compose down
```

Data is kept between runs. To delete it as well, run `docker compose down -v`.

## Running the tests

Unlike running the service, this needs JDK 21 on your machine as well as Docker.

```
docker compose up -d --wait postgres-test
./mvnw test
docker compose --profile tests down
```

On Windows, use `.\mvnw.cmd test`.

The last command stops the test database and also the service if it is running; the service's data is kept. A plain `docker compose down` does not stop the test database.
