#!/usr/bin/env python3
"""Fills a running InstaKlon API with demo data through its public endpoints:
users, follows, posts with real image uploads, likes and comments.

It goes through the real flow (upload, moderation, publishing), so the API, Kafka,
the NSFW model service and Garage must all be running. Re-running is safe: when
the demo users already exist it stops, unless --force is given to add more posts.

Post images: if the folder scripts/demo-photos/ holds image files (.jpg, .jpeg, .png
or .gif, at most 10 MB each), they are used in sorted file-name order, one per post in
the order of POSTS below; a post without a file gets a generated pattern. With no such
folder, or with --patterns, every post gets a generated pattern. A real photo can be
scored by the NSFW model like any upload; if a post ends up FLAGGED the script names
the file, because a flagged post never shows in a feed.
"""
import argparse
import json
import os
import random
import struct
import sys
import time
import urllib.error
import urllib.request
import uuid
import zlib
from pathlib import Path

API = os.environ.get("INSTAKLON_API", "http://localhost:8080")
PASSWORD = "demo12345"
USERS = ["demo", "ayse", "mehmet", "zeynep", "can"]
FOLLOWS = [("demo", "ayse"), ("demo", "mehmet"), ("demo", "zeynep"), ("can", "demo"), ("ayse", "mehmet"),
           ("mehmet", "ayse"), ("zeynep", "ayse"), ("can", "ayse")]

# (author, caption, pattern, seed). The seeds are not arbitrary: the NSFW model scores
# roughly two thirds of random striped images as 0.25-0.52 (flagged at 0.4), and a flagged
# post never shows up in a feed. These were each checked against the model and score 0.0.
POSTS = [
    ("ayse", "Morning coffee and a good book", "rings", 0),
    ("ayse", "Found this little street on the way home", "stripes", 13),
    ("ayse", "Weekend plans: absolutely nothing", "blocks", 2),
    ("mehmet", "New desk setup, finally done", "checker", 3),
    ("mehmet", "Trying out a new recipe tonight", "rings", 4),
    ("mehmet", "Sunday ride", "stripes", 5),
    ("zeynep", "The view from the top was worth it", "blocks", 6),
    ("zeynep", "Quiet evening", "checker", 7),
    ("can", "Match day!", "stripes", 8),
    ("can", "Late night coding session", "rings", 9),
    ("demo", "Hello from the demo account", "blocks", 10),
]
# (liker, post index)
LIKES = [("mehmet", 0), ("zeynep", 0), ("can", 0), ("demo", 0), ("demo", 3), ("ayse", 3), ("zeynep", 3),
         ("demo", 6), ("ayse", 6), ("ayse", 9), ("mehmet", 9), ("demo", 4), ("can", 1), ("demo", 8),
         ("ayse", 7), ("mehmet", 7), ("can", 7), ("ayse", 5), ("zeynep", 5)]
# (commenter, post index, text)
COMMENTS = [("mehmet", 0, "Which book is it?"), ("zeynep", 0, "Love this"), ("can", 0, "Same here"),
            ("ayse", 3, "That monitor arm is a great idea"), ("demo", 6, "Wow"), ("ayse", 6, "Where was this?"),
            ("mehmet", 9, "Do you ever sleep?"),
            ("ayse", 7, "Those lights!"), ("can", 7, "Perfect spot for a tea"), ("zeynep", 5, "Which route?")]

PHOTO_DIR = Path(__file__).resolve().parent / "demo-photos"
PHOTO_TYPES = {".jpg": "image/jpeg", ".jpeg": "image/jpeg", ".png": "image/png", ".gif": "image/gif"}

PALETTES = [((233, 84, 32), (244, 205, 74), (30, 60, 114)), ((46, 134, 171), (246, 247, 235), (233, 79, 55)),
            ((95, 173, 86), (242, 193, 78), (53, 53, 53)), ((155, 93, 229), (241, 91, 181), (254, 228, 64)),
            ((0, 109, 119), (255, 221, 210), (226, 149, 120))]


def make_png(pattern, seed, size=480):
    """A hard-edged pattern, not a smooth gradient: the NSFW model flagged a plain
    gradient as nudity once, and flagged posts never show up in anyone's feed."""
    rng = random.Random(seed)
    a, b, c = PALETTES[seed % len(PALETTES)]
    cell = rng.choice([40, 60, 80])
    blocks = {}
    rows = []
    for y in range(size):
        row = bytearray([0])
        for x in range(size):
            if pattern == "stripes":
                color = (a, b, c)[((x + y) // cell) % 3]
            elif pattern == "checker":
                color = a if ((x // cell) + (y // cell)) % 2 == 0 else b
            elif pattern == "rings":
                dist = int(((x - size / 2) ** 2 + (y - size / 2) ** 2) ** 0.5)
                color = (a, b, c)[(dist // cell) % 3]
            else:
                key = (x // cell, y // cell)
                color = blocks.setdefault(key, (a, b, c)[rng.randrange(3)])
            row.extend(color)
        rows.append(bytes(row))
    raw = b"".join(rows)

    def chunk(kind, data):
        body = kind + data
        return struct.pack(">I", len(data)) + body + struct.pack(">I", zlib.crc32(body) & 0xFFFFFFFF)

    header = struct.pack(">IIBBBBB", size, size, 8, 2, 0, 0, 0)
    return b"\x89PNG\r\n\x1a\n" + chunk(b"IHDR", header) + chunk(b"IDAT", zlib.compress(raw, 9)) + chunk(b"IEND", b"")


def call(method, path, token=None, body=None, raw=None, content_type=None):
    headers = {"Accept-Language": "en"}
    data = None
    if body is not None:
        data = json.dumps(body).encode()
        headers["Content-Type"] = "application/json"
    if raw is not None:
        data, headers["Content-Type"] = raw, content_type
    if token:
        headers["Authorization"] = "Bearer " + token
    request = urllib.request.Request(API + path, data=data, method=method, headers=headers)
    try:
        with urllib.request.urlopen(request, timeout=30) as response:
            payload = response.read()
            return response.status, (json.loads(payload) if payload else None)
    except urllib.error.HTTPError as error:
        return error.code, error.read().decode(errors="replace")


def load_photos():
    """The image files in scripts/demo-photos/, sorted by name (empty when the folder is missing)."""
    if not PHOTO_DIR.is_dir():
        return []
    return sorted(f for f in PHOTO_DIR.iterdir() if f.is_file() and f.suffix.lower() in PHOTO_TYPES)


def multipart(image, filename="demo.png", image_type="image/png"):
    boundary = uuid.uuid4().hex
    parts = [
        ("--%s\r\nContent-Disposition: form-data; name=\"image\"; filename=\"%s\"\r\n"
         "Content-Type: %s\r\n\r\n" % (boundary, filename, image_type)).encode() + image + b"\r\n",
        ("--%s--\r\n" % boundary).encode(),
    ]
    return b"".join(parts), "multipart/form-data; boundary=" + boundary


def create_post(token, caption, image, filename, image_type):
    """The two-step upload (ADR-0014): the photo goes to media-service, the post is created from the key it returns.
    A post right after registration can meet a 503 while the new account is still on its way to core-service
    (Retry-After), so that answer is retried a few times."""
    raw, content_type = multipart(image, filename, image_type)
    status, media = call("POST", "/api/media", token, raw=raw, content_type=content_type)
    if status != 201:
        return status, media
    for _ in range(10):
        status, post = call("POST", "/api/posts", token, body={"mediaKey": media["mediaKey"], "caption": caption})
        if status != 503:
            return status, post
        time.sleep(1)
    return status, post


def sign_in(name):
    """Returns (session, existed_already)."""
    email = name + "@example.com"
    status, body = call("POST", "/api/auth/register", body={"username": name, "email": email, "password": PASSWORD})
    if status == 201:
        return body, False
    if status == 409:
        status, body = call("POST", "/api/auth/login", body={"email": email, "password": PASSWORD})
        if status == 200:
            return body, True
    sys.exit("could not sign in as %s: HTTP %s %s" % (name, status, body))


def main():
    parser = argparse.ArgumentParser(description=__doc__.split("\n")[0])
    parser.add_argument("--force", action="store_true", help="add posts, likes and comments even if the demo users exist")
    parser.add_argument("--patterns", action="store_true",
                        help="ignore scripts/demo-photos/ and draw generated patterns for every post")
    args = parser.parse_args()

    status, _ = call("GET", "/v3/api-docs")
    if status != 200:
        sys.exit("the API does not answer at %s (HTTP %s). Start it first." % (API, status))

    sessions, existed = {}, {}
    for name in USERS:
        sessions[name], existed[name] = sign_in(name)
    print("users: %s" % ", ".join("%s%s" % (n, " (already there)" if existed[n] else "") for n in USERS))

    if all(existed.values()) and not args.force:
        print("The demo users already exist, so nothing else was added (use --force to add more posts).")
        return print_summary()

    for follower, followee in FOLLOWS:
        status, _ = call("POST", "/api/users/%d/follow" % sessions[followee]["userId"], sessions[follower]["accessToken"])
        if status not in (200, 201, 409):
            sys.exit("follow %s -> %s failed: HTTP %s" % (follower, followee, status))
    print("follows: %d" % len(FOLLOWS))

    photos = [] if args.patterns else load_photos()
    if photos:
        print("photos: %d in %s, used for the first %d of %d posts" % (len(photos), PHOTO_DIR, min(len(photos), len(POSTS)), len(POSTS)))
        if len(photos) > len(POSTS):
            print("note: %d photos are left over (there are only %d posts)" % (len(photos) - len(POSTS), len(POSTS)))

    post_ids, files = [], []
    for index, (author, caption, pattern, seed) in enumerate(POSTS):
        if index < len(photos):
            photo = photos[index]
            image, name, image_type = photo.read_bytes(), photo.name, PHOTO_TYPES[photo.suffix.lower()]
        else:
            image, name, image_type = make_png(pattern, seed), "demo.png", "image/png"
        files.append(name if index < len(photos) else "(generated %s pattern)" % pattern)
        status, post = create_post(sessions[author]["accessToken"], caption, image, name, image_type)
        if status != 201:
            sys.exit("upload by %s failed: HTTP %s %s" % (author, status, post))
        post_ids.append(post["id"])

    outcome = {}
    for index, post_id in enumerate(post_ids):
        token = sessions[POSTS[index][0]]["accessToken"]
        for _ in range(60):
            status, post = call("GET", "/api/posts/%d" % post_id, token)
            if post["status"] != "PENDING":
                break
            time.sleep(0.5)
        outcome[post_id] = post["status"]
    counts = {s: list(outcome.values()).count(s) for s in set(outcome.values())}
    print("posts: %d uploaded, moderation: %s" % (len(post_ids), counts))
    for index, post_id in enumerate(post_ids):
        if outcome[post_id] != "PUBLISHED":
            print("WARNING: %s's post %r (%s) is %s and will not appear in any feed"
                  % (POSTS[index][0], POSTS[index][1], files[index], outcome[post_id]))

    for liker, index in LIKES:
        if outcome[post_ids[index]] == "PUBLISHED":
            call("POST", "/api/posts/%d/like" % post_ids[index], sessions[liker]["accessToken"])
    for commenter, index, text in COMMENTS:
        if outcome[post_ids[index]] == "PUBLISHED":
            call("POST", "/api/posts/%d/comments" % post_ids[index], sessions[commenter]["accessToken"], body={"body": text})
    print("likes: %d, comments: %d" % (len(LIKES), len(COMMENTS)))
    print_summary()


def print_summary():
    print("\nLog in with any of these (password %s for all):" % PASSWORD)
    for name in USERS:
        print("  %s@example.com%s" % (name, "   <- follows ayse, mehmet and zeynep, so its feed has posts" if name == "demo" else ""))


if __name__ == "__main__":
    main()
