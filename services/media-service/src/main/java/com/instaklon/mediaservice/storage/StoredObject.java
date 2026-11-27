package com.instaklon.mediaservice.storage;

/** What was read from storage: the bytes and the content type they were stored with. */
public record StoredObject(byte[] content, String contentType) {
}
