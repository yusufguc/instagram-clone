// The fixed load test used to measure every version of InstaKlon (v0 monolith, later v1..v5). Anything that could
// differ between two runs (data, traffic shape, rates, durations) is pinned here, so a change in the numbers means
// a change in the system. See bench/README.md.
//
//   k6 run bench/load-test.js                   MODE=full (default): the measured run, ~4 minutes
//   k6 run -e MODE=stress bench/load-test.js    the same shape at 10x the peak, to look for the limit
//   k6 run -e MODE=smoke bench/load-test.js     everything shortened to ~20 s, to check the harness itself
//   k6 run -e MODE=warmup bench/load-test.js    30 s of light traffic so the JVM is warm; no thresholds
import http from 'k6/http';
import exec from 'k6/execution';
import { check, sleep } from 'k6';
import { randomSeed } from 'k6';
import { Trend, Counter } from 'k6/metrics';

const BASE_URL = __ENV.BASE_URL || 'http://localhost:8080';
const MODE = __ENV.MODE || 'full';
const SEED = Number(__ENV.SEED || 20260101);

const STRESS = MODE === 'stress';
const SMOKE = MODE === 'smoke';
const WARMUP = MODE === 'warmup';

const PEAK_RATE = Number(__ENV.PEAK_RATE || (STRESS ? 1500 : 150));
const THINK_TIME = Number(__ENV.THINK_TIME || (STRESS ? 0.05 : 1));
const MAX_VUS = Number(__ENV.MAX_VUS || (STRESS ? 600 : 250));

// The data set. Warm-up registers its own, smaller set under another name prefix: the measured run registers
// bench_u0..bench_u49 on the same database right after it, and a username can only be taken once.
const USER_PREFIX = WARMUP ? 'bench_w' : 'bench_u';
const SETUP_USERS = WARMUP ? 10 : 50;
const POSTERS = WARMUP ? 3 : 10; // the first users post; everyone follows them, so feeds are full
const READ_POSTS_PER_POSTER = WARMUP ? 3 : 10; // 10 x 10 = 100 posts the mixed traffic reads, likes and comments on
const NOTIFY_POSTS_PER_POSTER = WARMUP ? 0 : 2; // 10 x 2 = 20 posts that are never liked in setup (see notify_pipeline)
const LIKES_PER_USER = 10;
const SETUP_READY_TIMEOUT_MS = 60000;

const sampleImage = open('./assets/sample.jpg', 'b');

// Each VU is its own JavaScript runtime, so each one is seeded: the same SEED always gives the same sequence per VU.
// (Which VU picks up which iteration still depends on timing, so the traffic is repeatable in shape, not request
// for request.)
randomSeed(SEED + __VU);

// Time from the first upload request (the photo, since v4 step 5 two requests) starting until the post is first read as something other than PENDING: how long the
// outbox -> Kafka -> moderation -> status update chain takes. This is what splitting out the moderation service (v1)
// changes.
const uploadToPublished = new Trend('upload_to_published', true);
const uploadTimeouts = new Counter('upload_timeouts');
// Time from a like until the post author's notification list shows it: the path through the outbox and Kafka to
// the notification consumer. This is what splitting out the notification service (v3) changes.
const likeToNotification = new Trend('like_to_notification', true);
const notificationTimeouts = new Counter('notification_timeouts');

// Liking something already liked answers 409, and taking back a like that is not there answers 404. With random
// users and posts both happen, and neither is a failure of the server, so they must not count towards
// http_req_failed (every other 4xx and every 5xx still does).
const likeStatuses = http.expectedStatuses({ min: 200, max: 299 }, 409);
const unlikeStatuses = http.expectedStatuses({ min: 200, max: 299 }, 404);

// Latency of the polling requests is not what is being compared (they are many, cheap and tagged apart), and they
// run in other scenarios anyway: the comparable numbers come from the scenario named "mixed" only.
const POLL_INTERVAL_S = 0.2;
const POLL_TIMEOUT_MS = 30000;

function scenarios() {
  if (WARMUP) {
    return {
      mixed: mixedScenario([{ target: 5, duration: '30s' }], 5, 20),
    };
  }
  if (SMOKE) {
    return {
      mixed: mixedScenario([
        { target: 5, duration: '8s' },
        { target: 20, duration: '4s' },
        { target: 20, duration: '4s' },
        { target: 5, duration: '4s' },
      ], 5, 50),
      upload_pipeline: pipelineScenario('uploadPipeline', 1, '20s', 20, 40),
      notify_pipeline: pipelineScenario('notifyPipeline', 2, '20s', 20, 40),
    };
  }
  return {
    // Same shape as the old k6/load-test.js: the README's average load for two minutes, then up to the peak.
    mixed: mixedScenario([
      { target: 12, duration: '2m' },
      { target: PEAK_RATE, duration: '30s' },
      { target: PEAK_RATE, duration: '1m' },
      { target: 12, duration: '30s' },
    ], 12, MAX_VUS),
    upload_pipeline: pipelineScenario('uploadPipeline', 1, '4m', 40, 80),
    notify_pipeline: pipelineScenario('notifyPipeline', 2, '4m', 60, 120),
  };
}

function mixedScenario(stages, startRate, maxVUs) {
  return {
    executor: 'ramping-arrival-rate',
    startRate,
    timeUnit: '1s',
    stages,
    preAllocatedVUs: Math.min(50, maxVUs),
    maxVUs,
    exec: 'mixedTraffic',
  };
}

// Each iteration waits for something to happen (up to 30 s), so many are in flight at once: that needs many VUs.
function pipelineScenario(execName, rate, duration, preAllocatedVUs, maxVUs) {
  return { executor: 'constant-arrival-rate', rate, timeUnit: '1s', duration, preAllocatedVUs, maxVUs, exec: execName };
}

export const options = {
  scenarios: scenarios(),
  // Threshold on sub-metrics so that k6 lists them in the summary; the pipeline ones are lenient on purpose,
  // they exist so that the summary reports p50/p95/p99 of those trends.
  thresholds: WARMUP ? {} : {
    'http_req_duration{scenario:mixed}': ['p(95)<500'],
    'http_req_failed{scenario:mixed}': ['rate<0.01'],
    'http_reqs{scenario:mixed}': ['count>=0'], // only so that the request count of mixed shows in the summary
    // Only so that the number of 429 answers (all scenarios, setup included) shows in the summary: the gateway's rate
    // limit must never fire in a measured run (ADR-0011). Not a pass/fail condition; the report states the count.
    'http_reqs{status:429}': ['count>=0'],
    'upload_to_published': ['p(95)<30000'],
    'like_to_notification': ['p(95)<30000'],
  },
  summaryTrendStats: ['avg', 'min', 'med', 'p(90)', 'p(95)', 'p(99)', 'max'],
  // setup() uploads ~120 images and waits for moderation; the default limit is 60 s.
  setupTimeout: '10m',
};

function pick(array) {
  return array[Math.floor(Math.random() * array.length)];
}

function auth(user) {
  return { Authorization: `Bearer ${user.accessToken}` };
}

// A post is made in two requests since ADR-0014 step 5: the photo goes to media-service (POST /api/media, through the
// gateway) and comes back as a mediaKey, then the post is created from that key. Returns the response of whichever
// request ended it: the first one that failed, or the post's.
function uploadPost(user, caption) {
  const uploaded = http.post(`${BASE_URL}/api/media`, {
    image: http.file(sampleImage, 'sample.jpg', 'image/jpeg'),
  }, { headers: auth(user) });
  if (uploaded.status !== 201) {
    return uploaded;
  }
  return http.post(`${BASE_URL}/api/posts`, JSON.stringify({ mediaKey: uploaded.json('mediaKey'), caption }),
    { headers: { ...auth(user), 'Content-Type': 'application/json' } });
}

// setup() runs once, before any VU starts iterating. It uses the real API (not tools/seeder, which writes to a
// separate database) so the data is the same kind the app produces itself.
export function setup() {
  randomSeed(SEED);

  const users = [];
  for (let i = 0; i < SETUP_USERS; i++) {
    const username = `${USER_PREFIX}${i}`;
    const res = http.post(`${BASE_URL}/api/auth/register`, JSON.stringify({
      username,
      email: `${username}@example.com`,
      password: 'password123',
    }), { headers: { 'Content-Type': 'application/json' } });

    if (!check(res, { 'register succeeded': (r) => r.status === 201 })) {
      exec.test.abort(`register ${username} failed with ${res.status}: ${res.body}`);
    }
    const body = res.json();
    users.push({ userId: body.userId, username, accessToken: body.accessToken });
  }

  const posters = users.slice(0, POSTERS);
  const readPostIds = [];
  const notifyPosts = []; // { id, ownerIndex }: the owner is the one who is notified when someone likes it
  const allPosts = []; // { id, ownerIndex } of everything uploaded, for the readiness wait below
  posters.forEach((poster, ownerIndex) => {
    for (let i = 0; i < READ_POSTS_PER_POSTER + NOTIFY_POSTS_PER_POSTER; i++) {
      const res = uploadPost(poster, `bench post ${i}`);

      if (!check(res, { 'post created': (r) => r.status === 201 })) {
        exec.test.abort(`upload failed with ${res.status}: ${res.body}`);
      }
      const id = res.json('id');
      allPosts.push({ id, ownerIndex });
      if (i < READ_POSTS_PER_POSTER) {
        readPostIds.push(id);
      } else {
        notifyPosts.push({ id, ownerIndex });
      }
    }
  });

  // Posts moderate asynchronously (PENDING -> PUBLISHED via Kafka). Wait until none is PENDING any more: while a
  // post is PENDING other users cannot see it (liking it answers 404), and the measured traffic must find every
  // post readable instead of racing the pipeline. Not a blind sleep: it ends as soon as the last one is done, and
  // the run is aborted if that never happens.
  const deadline = Date.now() + SETUP_READY_TIMEOUT_MS;
  let waiting = allPosts;
  while (waiting.length > 0) {
    waiting = waiting.filter((p) => {
      const res = http.get(`${BASE_URL}/api/posts/${p.id}`, { headers: auth(posters[p.ownerIndex]) });
      return res.status !== 200 || res.json('status') === 'PENDING';
    });
    if (waiting.length > 0) {
      if (Date.now() > deadline) {
        exec.test.abort(`${waiting.length} setup posts still PENDING after ${SETUP_READY_TIMEOUT_MS / 1000} s`);
      }
      sleep(0.5);
    }
  }

  // Without follows every feed is empty and the test would measure a request that does no work. Everyone follows
  // every poster (public accounts accept at once), so a feed holds the posters' posts and has to be assembled.
  for (const user of users) {
    for (const poster of posters) {
      if (poster.userId === user.userId) {
        continue;
      }
      const res = http.post(`${BASE_URL}/api/users/${poster.userId}/follow`, null, { headers: auth(user) });
      check(res, { 'follow accepted': (r) => r.status === 200 || r.status === 201 });
    }
  }

  // Likes give Discover a ranking to read. Only read posts are liked: a notify post must stay unliked, because
  // a LIKE notification is de-duplicated per (recipient, actor, post) and a repeat would never show up.
  for (const user of users) {
    for (let i = 0; i < LIKES_PER_USER; i++) {
      http.post(`${BASE_URL}/api/posts/${pick(readPostIds)}/like`, null,
          { headers: auth(user), responseCallback: likeStatuses });
    }
  }

  return { users, readPostIds, notifyPosts };
}

// The traffic mix for one iteration, weighted toward reads. It mirrors real Instagram-like usage: everyone scrolls,
// fewer people comment.
export function mixedTraffic(data) {
  const user = pick(data.users);
  const headers = auth(user);
  const roll = Math.random();

  if (roll < 0.5) {
    const res = http.get(`${BASE_URL}/api/feed`, { headers });
    check(res, { 'feed ok': (r) => r.status === 200 });
  } else if (roll < 0.75) {
    const res = http.get(`${BASE_URL}/api/discover`, { headers });
    check(res, { 'discover ok': (r) => r.status === 200 });
  } else if (roll < 0.9) {
    const postId = pick(data.readPostIds);
    const likeRes = http.post(`${BASE_URL}/api/posts/${postId}/like`, null, { headers, responseCallback: likeStatuses });
    check(likeRes, { 'like ok or already liked': (r) => r.status === 200 || r.status === 409 });
    http.del(`${BASE_URL}/api/posts/${postId}/like`, null, { headers, responseCallback: unlikeStatuses });
  } else {
    const postId = pick(data.readPostIds);
    const res = http.post(`${BASE_URL}/api/posts/${postId}/comments`,
        JSON.stringify({ body: 'nice post!' }),
        { headers: { ...headers, 'Content-Type': 'application/json' } });
    check(res, { 'comment ok': (r) => r.status === 201 });
  }

  sleep(THINK_TIME);
}

// One user uploads a picture; then the post is read every 200 ms until moderation has let it out of PENDING.
export function uploadPipeline(data) {
  const poster = data.users[exec.scenario.iterationInTest % POSTERS];
  // From the start of the FIRST request (the photo's upload), as in v3: the second request is part of what the user waits for.
  const started = Date.now();
  const res = uploadPost(poster, 'bench upload');
  if (!check(res, { 'upload ok': (r) => r.status === 201 })) {
    uploadTimeouts.add(1); // nothing to wait for: counted with the timeouts so it cannot go unnoticed
    return;
  }
  const postId = res.json('id');

  while (Date.now() - started < POLL_TIMEOUT_MS) {
    const poll = http.get(`${BASE_URL}/api/posts/${postId}`, { headers: auth(poster), tags: { poll: 'true' } });
    if (poll.status === 200 && poll.json('status') !== 'PENDING') {
      uploadToPublished.add(Date.now() - started);
      return;
    }
    sleep(POLL_INTERVAL_S);
  }
  uploadTimeouts.add(1);
}

// One user likes a post that nobody has liked in this run; then its author's notification list is read every
// 200 ms until the LIKE shows up.
export function notifyPipeline(data) {
  // Iteration n gets its own (actor, post) pair: actors are the non-posters (40), posts the 20 notify posts, so 800
  // pairs. A repeated pair would be a duplicate like (409) with no new notification, and would time out.
  const n = exec.scenario.iterationInTest;
  const actor = data.users[POSTERS + (n % (data.users.length - POSTERS))];
  const target = data.notifyPosts[Math.floor(n / (data.users.length - POSTERS)) % data.notifyPosts.length];
  const owner = data.users[target.ownerIndex];

  const started = Date.now();
  const likeRes = http.post(`${BASE_URL}/api/posts/${target.id}/like`, null, { headers: auth(actor), responseCallback: likeStatuses });
  if (!check(likeRes, { 'notify like ok': (r) => r.status === 200 })) {
    notificationTimeouts.add(1);
    return;
  }

  while (Date.now() - started < POLL_TIMEOUT_MS) {
    const poll = http.get(`${BASE_URL}/api/notifications`, { headers: auth(owner), tags: { poll: 'true' } });
    if (poll.status === 200 && poll.json().some(
        (x) => x.type === 'LIKE' && x.actorUserId === actor.userId && x.postId === target.id)) {
      likeToNotification.add(Date.now() - started);
      return;
    }
    sleep(POLL_INTERVAL_S);
  }
  notificationTimeouts.add(1);
}
