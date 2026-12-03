-- identity-service keeps its data in a database of its own, owned by a database user of its own, on this server
-- (ADR-0017). scripts/setup.sh creates both on volumes that existed before this file did.
CREATE ROLE identity LOGIN PASSWORD 'identity';
CREATE DATABASE identity OWNER identity;
