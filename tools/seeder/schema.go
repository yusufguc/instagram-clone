package main

import (
	"context"

	"github.com/jackc/pgx/v5/pgxpool"
)

// createSchema creates a minimal throwaway schema for seeding purposes.
// This is NOT the real application schema (that will come from Flyway
// migrations once the Spring Boot monolith is built) — just enough
// structure to prove the seeder can talk to Postgres.
func createSchema(ctx context.Context, pool *pgxpool.Pool) error {
	_, err := pool.Exec(ctx, `
		CREATE TABLE IF NOT EXISTS users (
			id SERIAL PRIMARY KEY,
			username TEXT NOT NULL UNIQUE,
			email TEXT NOT NULL UNIQUE,
			created_at TIMESTAMPTZ NOT NULL DEFAULT now()
		);

		CREATE TABLE IF NOT EXISTS posts (
			id SERIAL PRIMARY KEY,
			user_id INTEGER NOT NULL REFERENCES users(id),
			caption TEXT NOT NULL,
			status TEXT NOT NULL DEFAULT 'PUBLISHED',
			created_at TIMESTAMPTZ NOT NULL DEFAULT now()
		);

		CREATE TABLE IF NOT EXISTS follows (
			follower_id INTEGER NOT NULL REFERENCES users(id),
			followee_id INTEGER NOT NULL REFERENCES users(id),
			created_at TIMESTAMPTZ NOT NULL DEFAULT now(),
			PRIMARY KEY (follower_id, followee_id)
		);
	`)
	return err
}
