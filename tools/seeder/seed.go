package main

import (
	"context"
	"fmt"
	"math/rand"

	"github.com/brianvoe/gofakeit/v7"
	"github.com/jackc/pgx/v5/pgxpool"
)

// seedUsers inserts n fake users and returns their generated IDs.
func seedUsers(ctx context.Context, pool *pgxpool.Pool, n int) ([]int, error) {
	ids := make([]int, 0, n)
	for i := 0; i < n; i++ {
		username := fmt.Sprintf("%s_%d", gofakeit.Username(), i+1)
		email := fmt.Sprintf("%s_%d@example.com", gofakeit.Username(), i+1)

		var id int
		err := pool.QueryRow(ctx,
			`INSERT INTO users (username, email) VALUES ($1, $2) RETURNING id`,
			username, email,
		).Scan(&id)
		if err != nil {
			return nil, fmt.Errorf("insert user %d: %w", i, err)
		}
		ids = append(ids, id)
	}
	return ids, nil
}

// seedPosts inserts postsPerUser posts for each user in userIDs.
func seedPosts(ctx context.Context, pool *pgxpool.Pool, userIDs []int, postsPerUser int) (int, error) {
	count := 0
	for _, userID := range userIDs {
		for i := 0; i < postsPerUser; i++ {
			_, err := pool.Exec(ctx,
				`INSERT INTO posts (user_id, caption) VALUES ($1, $2)`,
				userID, gofakeit.Sentence(8),
			)
			if err != nil {
				return count, fmt.Errorf("insert post for user %d: %w", userID, err)
			}
			count++
		}
	}
	return count, nil
}

// seedFollows makes each user in userIDs follow followsPerUser distinct,
// randomly chosen other users. Duplicate pairs are skipped (ON CONFLICT).
func seedFollows(ctx context.Context, pool *pgxpool.Pool, userIDs []int, followsPerUser int) (int, error) {
	count := 0
	for _, followerID := range userIDs {
		candidates := make([]int, 0, len(userIDs)-1)
		for _, id := range userIDs {
			if id != followerID {
				candidates = append(candidates, id)
			}
		}
		rand.Shuffle(len(candidates), func(i, j int) {
			candidates[i], candidates[j] = candidates[j], candidates[i]
		})

		limit := followsPerUser
		if limit > len(candidates) {
			limit = len(candidates)
		}

		for _, followeeID := range candidates[:limit] {
			tag, err := pool.Exec(ctx,
				`INSERT INTO follows (follower_id, followee_id) VALUES ($1, $2) ON CONFLICT DO NOTHING`,
				followerID, followeeID,
			)
			if err != nil {
				return count, fmt.Errorf("insert follow %d -> %d: %w", followerID, followeeID, err)
			}
			count += int(tag.RowsAffected())
		}
	}
	return count, nil
}
