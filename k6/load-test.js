import http from 'k6/http';
import { check, sleep } from 'k6';

const BASE_URL = __ENV.BASE_URL || 'http://localhost:8080';
const SETUP_USERS = 20;
const POSTS_PER_USER = 2;
const testImage = open('./assets/test.png', 'b');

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
  for (const user of users.slice(0, 5)) {
    for (let i = 0; i < POSTS_PER_USER; i++) {
      const res = http.post(`${BASE_URL}/api/posts`, {
        caption: `load test post ${i}`,
        image: http.file(testImage, 'test.png', 'image/png'),
      }, { headers: { Authorization: `Bearer ${user.accessToken}` } });

      check(res, { 'post created': (r) => r.status === 201 });
      postIds.push(res.json('id'));
    }
  }

  // Posts moderate asynchronously (PENDING -> PUBLISHED via Kafka); give
  // the consumer a moment so feed/discover/like/comment calls below find
  // them already PUBLISHED instead of racing the pipeline.
  sleep(5);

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
        { target: 150, duration: '30s' },
        { target: 150, duration: '1m' },
        { target: 12, duration: '30s' },
      ],
      preAllocatedVUs: 50,
      maxVUs: 250,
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
    const likeRes = http.post(`${BASE_URL}/api/posts/${postId}/like`, null, { headers });
    check(likeRes, { 'like ok or already liked': (r) => r.status === 200 || r.status === 409 });
    http.del(`${BASE_URL}/api/posts/${postId}/like`, null, { headers });
  }
  else {
    const postId = pick(data.postIds);
    const res = http.post(`${BASE_URL}/api/posts/${postId}/comments`,
        JSON.stringify({ body: 'nice post!' }),
        { headers: { ...headers, 'Content-Type': 'application/json' } });
    check(res, { 'comment ok': (r) => r.status === 201 });
  }

  sleep(1);
}
