-- notification-service keeps its data in a database of its own on this server (ADR-0013). scripts/setup.sh creates it
-- on volumes that existed before this file did.
CREATE DATABASE notification;
