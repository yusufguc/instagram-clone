import http from 'k6/http';
import { check, sleep } from 'k6';

const BASE_URL = __ENV.BASE_URL || 'http://localhost:8080';
// The defaults are the README's targets. To look for the limit instead, raise the peak and shorten the think time
// (fewer virtual users are then needed for the same rate), e.g.
//   k6 run -e PEAK_RATE=1500 -e THINK_TIME=0.05 -e MAX_VUS=600 k6/load-test.js
const PEAK_RATE = Number(__ENV.PEAK_RATE || 150);
const THINK_TIME = Number(__ENV.THINK_TIME || 1);
const MAX_VUS = Number(__ENV.MAX_VUS || 250);
const SETUP_USERS = 50;
const POSTERS = 10; // the first users post; everyone follows them, so feeds are full
const POSTS_PER_USER = 10;
const LIKES_PER_USER = 10;
const testImage = open('./assets/test.png', 'b');

// Liking something already liked answers 409, and taking back a like that is not there answers 404. With random
// users and posts both happen, and neither is a failure of the server, so they must not count towards
// http_req_failed (every other 4xx and every 5xx still does).
const likeStatuses = http.expectedStatuses({ min: 200, max: 299 }, 409);
const unlikeStatuses = http.expectedStatuses({ min: 200, max: 299 }, 404);

// setup() runs once, before any VU starts iterating. It registers real
// users through the actual API (not tools/seeder — that writes to a
// separate instaklon_seed DB with a throwaway schema, see README) and
// uploads a few posts so the load test has real data to read/like/comment
// on instead of hitting empty feeds the whole time.
export function setup() {
  const users = [];

  for (let i = 0; i < SETUP_USERS; i++) {
    const username = `k6user${i}_${Date.now()}`;
    const res = http.post(`${BASE_URL}/api/auth/register`, JSON.stringify({
      username,
      email: `${username}@example.com`,
      password: 'password123',
    }), { headers: { 'Content-Type': 'application/json' } });

    check(res, { 'register succeeded': (r) => r.status === 201 });
    const body = res.json();
    users.push({ userId: body.userId, username, accessToken: body.accessToken });
  }

  const postIds = [];
  for (const user of users.slice(0, POSTERS)) {
    for (let i = 0; i < POSTS_PER_USER; i++) {
      const res = http.post(`${BASE_URL}/api/posts`, {
        caption: `load test post ${i}`,
        image: http.file(testImage, 'test.png', 'image/png'),
      }, { headers: { Authorization: `Bearer ${user.accessToken}` } });

      check(res, { 'post created': (r) => r.status === 201 });
      postIds.push(res.json('id'));
    }
  }

  // Without follows every feed is empty and the test would measure a request that does no work. Everyone follows
  // every poster (public accounts accept at once), so a feed holds the posters' posts and has to be assembled.
  for (const user of users) {
    for (const poster of users.slice(0, POSTERS)) {
      if (poster.userId === user.userId) {
        continue;
      }
      const res = http.post(`${BASE_URL}/api/users/${poster.userId}/follow`, null,
          { headers: { Authorization: `Bearer ${user.accessToken}` } });
      check(res, { 'follow accepted': (r) => r.status === 200 || r.status === 201 });
    }
  }

  // Likes give Discover a ranking to read.
  for (const user of users) {
    for (let i = 0; i < LIKES_PER_USER; i++) {
      http.post(`${BASE_URL}/api/posts/${pick(postIds)}/like`, null,
          { headers: { Authorization: `Bearer ${user.accessToken}` }, responseCallback: likeStatuses });
    }
  }

  // Posts moderate asynchronously (PENDING -> PUBLISHED via Kafka); give
  // the consumer a moment so feed/discover/like/comment calls below find
  // them already PUBLISHED instead of racing the pipeline.
  sleep(10);

  return { users, postIds };
}

function pick(array) {
  return array[Math.floor(Math.random() * array.length)];
}

export const options = {
  scenarios: {
    // README's stated average load target.
    average_load: {
      executor: 'constant-arrival-rate',
      rate: 12,
      timeUnit: '1s',
      duration: '2m',
      preAllocatedVUs: 20,
      maxVUs: 50,
      exec: 'mixedTraffic',
    },
    // README's stated peak, run right after the average-load window.
    peak_load: {
      executor: 'ramping-arrival-rate',
      startRate: 12,
      timeUnit: '1s',
      stages: [
        { target: PEAK_RATE, duration: '30s' },
        { target: PEAK_RATE, duration: '1m' },
        { target: 12, duration: '30s' },
      ],
      preAllocatedVUs: 50,
      maxVUs: MAX_VUS,
      startTime: '2m',
      exec: 'mixedTraffic',
    },
  },
  thresholds: {
    http_req_failed: ['rate<0.01'],
    http_req_duration: ['p(95)<500'],
  },
};

// The actual traffic mix for one iteration, weighted toward reads — this
// mirrors real Instagram-like usage: everyone scrolls, fewer people post.
export function mixedTraffic(data) {
  const user = pick(data.users);
  const headers = { Authorization: `Bearer ${user.accessToken}` };
  const roll = Math.random();

  if (roll < 0.5) {
    const res = http.get(`${BASE_URL}/api/feed`, { headers });
    check(res, { 'feed ok': (r) => r.status === 200 });
  }
  else if (roll < 0.75) {
    const res = http.get(`${BASE_URL}/api/discover`, { headers });
    check(res, { 'discover ok': (r) => r.status === 200 });
  }
  else if (roll < 0.9) {
    const postId = pick(data.postIds);
    const likeRes = http.post(`${BASE_URL}/api/posts/${postId}/like`, null, { headers, responseCallback: likeStatuses });
    check(likeRes, { 'like ok or already liked': (r) => r.status === 200 || r.status === 409 });
    http.del(`${BASE_URL}/api/posts/${postId}/like`, null, { headers, responseCallback: unlikeStatuses });
  }
  else {
    const postId = pick(data.postIds);
    const res = http.post(`${BASE_URL}/api/posts/${postId}/comments`,
        JSON.stringify({ body: 'nice post!' }),
        { headers: { ...headers, 'Content-Type': 'application/json' } });
    check(res, { 'comment ok': (r) => r.status === 201 });
  }

  sleep(THINK_TIME);
}
