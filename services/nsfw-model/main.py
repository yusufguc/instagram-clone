import cv2
import numpy as np
from fastapi import FastAPI, File, HTTPException, UploadFile
from nudenet import NudeDetector

# NudeNet is a region detector, not a single-label classifier: it returns one
# entry per detected body region (e.g. "FACE_FEMALE", "BUTTOCKS_EXPOSED"),
# each with its own confidence score. Only some regions are actually nudity —
# an exposed face, feet, armpit, or belly isn't. We collapse everything down
# to the single unsafe_score the moderation worker's API contract expects
# (see ADR-0004): the highest confidence among the regions that are nudity.
UNSAFE_LABELS = {
    "FEMALE_GENITALIA_EXPOSED",
    "MALE_GENITALIA_EXPOSED",
    "ANUS_EXPOSED",
    "FEMALE_BREAST_EXPOSED",
    "MALE_BREAST_EXPOSED",
    "BUTTOCKS_EXPOSED",
}

app = FastAPI(title="InstaKlon NSFW Model")
detector = NudeDetector()


@app.post("/classify")
async def classify(image: UploadFile = File(...)):
    image_bytes = await image.read()
    # NudeNet crashes with an AttributeError on undecodable input; decode here
    # so a bad upload is a clean 400 instead of a 500.
    decoded = cv2.imdecode(np.frombuffer(image_bytes, np.uint8), -1)
    if decoded is None:
        raise HTTPException(status_code=400, detail="not a decodable image")
    detections = detector.detect(decoded)
    unsafe_score = max(
        (detection["score"] for detection in detections if detection["class"] in UNSAFE_LABELS),
        default=0.0,
    )
    return {"unsafe_score": unsafe_score}


@app.get("/health")
def health():
    return {"status": "ok"}
