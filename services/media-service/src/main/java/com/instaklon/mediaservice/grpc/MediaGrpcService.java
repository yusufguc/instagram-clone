package com.instaklon.mediaservice.grpc;

import com.google.protobuf.UnsafeByteOperations;
import com.instaklon.contracts.media.CheckOwnerReply;
import com.instaklon.contracts.media.CheckOwnerRequest;
import com.instaklon.contracts.media.DownloadReply;
import com.instaklon.contracts.media.DownloadRequest;
import com.instaklon.contracts.media.MediaGrpc;
import com.instaklon.contracts.media.SignedUrlsReply;
import com.instaklon.contracts.media.SignedUrlsRequest;
import com.instaklon.mediaservice.OwnershipRepository;
import com.instaklon.mediaservice.storage.MediaStorage;
import com.instaklon.mediaservice.storage.ObjectMissingException;
import com.instaklon.mediaservice.storage.StorageUnavailableException;
import com.instaklon.mediaservice.storage.StoredObject;
import io.grpc.Status;
import io.grpc.stub.StreamObserver;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.stereotype.Service;

/** The three calls of libs/contracts' media.proto (ADR-0014). Spring Boot registers every gRPC service bean on the server. */
@Service
public class MediaGrpcService extends MediaGrpc.MediaImplBase {

	private static final Logger log = LoggerFactory.getLogger(MediaGrpcService.class);

	private final MediaStorage storage;
	private final OwnershipRepository ownership;

	public MediaGrpcService(MediaStorage storage, OwnershipRepository ownership) {
		this.storage = storage;
		this.ownership = ownership;
	}

	@Override
	public void download(DownloadRequest request, StreamObserver<DownloadReply> responseObserver) {
		if (request.getKey().isEmpty()) {
			responseObserver.onError(Status.INVALID_ARGUMENT.withDescription("key is required").asRuntimeException());
			return;
		}
		try {
			StoredObject object = storage.download(request.getKey());
			responseObserver.onNext(DownloadReply.newBuilder()
					// The array is not touched again, so it is wrapped rather than copied (a photo can be 10 MB).
					.setContent(UnsafeByteOperations.unsafeWrap(object.content()))
					.setContentType(object.contentType()).build());
			responseObserver.onCompleted();
		}
		catch (ObjectMissingException e) {
			responseObserver.onError(Status.NOT_FOUND.withDescription("no such object").asRuntimeException());
		}
		catch (StorageUnavailableException e) {
			log.warn("Download of {} failed: {}", request.getKey(), e.getMessage(), e);
			responseObserver.onError(Status.UNAVAILABLE.withDescription("storage is unavailable").asRuntimeException());
		}
	}

	@Override
	public void getSignedUrls(SignedUrlsRequest request, StreamObserver<SignedUrlsReply> responseObserver) {
		SignedUrlsReply.Builder reply = SignedUrlsReply.newBuilder();
		for (String key : request.getKeysList()) {
			reply.putUrls(key, storage.presignedUrl(key));
		}
		responseObserver.onNext(reply.build());
		responseObserver.onCompleted();
	}

	@Override
	public void checkOwner(CheckOwnerRequest request, StreamObserver<CheckOwnerReply> responseObserver) {
		CheckOwnerReply.Builder reply = CheckOwnerReply.newBuilder();
		ownership.thumbnailKeyIfOwnedBy(request.getMediaKey(), request.getUserId())
				.ifPresent(thumbnailKey -> reply.setOwned(true).setThumbnailKey(thumbnailKey));
		responseObserver.onNext(reply.build());
		responseObserver.onCompleted();
	}

}
