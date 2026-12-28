-- Signs the subscription's deliveries. NULL means they are not signed. An empty key cannot sign.
ALTER TABLE subscriptions ADD COLUMN secret text CHECK (secret <> '');
