CREATE TABLE subscriptions (
  id uuid PRIMARY KEY,
  url text NOT NULL
);

CREATE TABLE subscription_event_types (
  event_type text NOT NULL,
  subscription_id uuid NOT NULL REFERENCES subscriptions(id),
  PRIMARY KEY (event_type, subscription_id)
);

CREATE TABLE events (
  id text PRIMARY KEY,   -- chosen by the caller; the idempotency key
  type text NOT NULL,
  payload text NOT NULL, -- text, not jsonb, so the database does not rewrite the JSON
  created_at timestamptz NOT NULL DEFAULT now()
);

CREATE TABLE deliveries (
  event_id text NOT NULL REFERENCES events(id),
  subscription_id uuid NOT NULL REFERENCES subscriptions(id),
  status text NOT NULL DEFAULT 'pending' CHECK (status IN ('pending', 'delivered', 'failed')),
  attempts int NOT NULL DEFAULT 0,
  next_attempt_at timestamptz NOT NULL DEFAULT now(),
  last_error text,
  PRIMARY KEY (event_id, subscription_id)
);

CREATE INDEX deliveries_queue ON deliveries (subscription_id, next_attempt_at) WHERE status = 'pending';
