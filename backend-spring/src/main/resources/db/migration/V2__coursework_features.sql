CREATE TABLE roles (code VARCHAR(20) PRIMARY KEY);
INSERT INTO roles(code) VALUES ('ADMIN'), ('MANAGER'), ('CLIENT');
ALTER TABLE users ADD CONSTRAINT fk_users_role FOREIGN KEY (role) REFERENCES roles(code);
ALTER TABLE users ADD COLUMN uuid UUID NOT NULL DEFAULT gen_random_uuid() UNIQUE;
ALTER TABLE services ADD COLUMN uuid UUID NOT NULL DEFAULT gen_random_uuid() UNIQUE;
ALTER TABLE users ADD COLUMN must_change_password BOOLEAN NOT NULL DEFAULT FALSE;
ALTER TABLE users ADD COLUMN auth_version INTEGER NOT NULL DEFAULT 0;

CREATE TABLE refresh_sessions (
    token_hash VARCHAR(64) PRIMARY KEY,
    user_id INTEGER NOT NULL REFERENCES users(id) ON DELETE CASCADE,
    expires_at TIMESTAMP WITH TIME ZONE NOT NULL
);
CREATE INDEX idx_refresh_sessions_user ON refresh_sessions(user_id, expires_at);

ALTER TABLE services ADD COLUMN active BOOLEAN NOT NULL DEFAULT TRUE;
ALTER TABLE orders ADD COLUMN uuid UUID NOT NULL DEFAULT gen_random_uuid() UNIQUE;
ALTER TABLE orders ADD COLUMN version BIGINT NOT NULL DEFAULT 0;
ALTER TABLE orders ADD COLUMN updated_at TIMESTAMP;
UPDATE orders SET updated_at = created_at;
ALTER TABLE orders ALTER COLUMN updated_at SET NOT NULL;
ALTER TABLE orders ADD COLUMN urgent BOOLEAN NOT NULL DEFAULT FALSE;
ALTER TABLE orders ADD COLUMN description VARCHAR(1000);
ALTER TABLE orders ADD COLUMN external_code VARCHAR(80) UNIQUE;
UPDATE orders SET external_code = CAST(uuid AS VARCHAR(80));
ALTER TABLE orders ALTER COLUMN external_code SET NOT NULL;
CREATE INDEX idx_orders_urgent ON orders(urgent);
CREATE INDEX idx_orders_total_cost ON orders(total_cost);

CREATE TABLE order_tags (
    order_id INTEGER NOT NULL REFERENCES orders(id) ON DELETE CASCADE,
    tag VARCHAR(40) NOT NULL,
    PRIMARY KEY (order_id, tag)
);
CREATE INDEX idx_order_tags_tag ON order_tags(tag);

ALTER TABLE order_comments ADD COLUMN pinned BOOLEAN NOT NULL DEFAULT FALSE;
ALTER TABLE order_comments ADD COLUMN updated_at TIMESTAMP;
ALTER TABLE audit_log ADD COLUMN correlation_id UUID;
ALTER TABLE audit_log ADD COLUMN entity_uuid UUID;
UPDATE audit_log SET entity_uuid = (
    SELECT uuid FROM orders WHERE orders.id = audit_log.entity_id
) WHERE entity_type = 'ORDER';
UPDATE audit_log SET entity_uuid = (
    SELECT uuid FROM users WHERE users.id = audit_log.entity_id
) WHERE entity_type = 'USER';
