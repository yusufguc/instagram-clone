package main

import (
	"context"
	"flag"
	"fmt"
	"log"

	"github.com/jackc/pgx/v5/pgxpool"
)

func main() {
	dbURL := flag.String("db-url", "postgres://instaklon:instaklon@localhost:5433/instaklon_seed", "PostgreSQL connection string")
	userCount := flag.Int("users", 50, "number of fake users to create")
	postsPerUser := flag.Int("posts-per-user", 5, "average number of posts per user")
	followsPerUser := flag.Int("follows-per-user", 10, "average number of follows per user")
	flag.Parse()

	ctx := context.Background()

	pool, err := pgxpool.New(ctx, *dbURL)
	if err != nil {
		log.Fatalf("unable to create connection pool: %v", err)
	}
	defer pool.Close()

	if err := pool.Ping(ctx); err != nil {
		log.Fatalf("unable to reach database: %v", err)
	}

	fmt.Println("connected to database, seeding...")

	if err := createSchema(ctx, pool); err != nil {
		log.Fatalf("unable to create schema: %v", err)
	}

	userIDs, err := seedUsers(ctx, pool, *userCount)
	if err != nil {
		log.Fatalf("unable to seed users: %v", err)
	}

	postCount, err := seedPosts(ctx, pool, userIDs, *postsPerUser)
	if err != nil {
		log.Fatalf("unable to seed posts: %v", err)
	}

	followCount, err := seedFollows(ctx, pool, userIDs, *followsPerUser)
	if err != nil {
		log.Fatalf("unable to seed follows: %v", err)
	}

	fmt.Printf("done: %d users, %d posts, %d follows\n", len(userIDs), postCount, followCount)
}
