package com.instaklon.mediaservice;

import com.instaklon.contracts.media.CheckOwnerReply;
import com.instaklon.contracts.media.CheckOwnerRequest;
import com.instaklon.contracts.media.DownloadReply;
import com.instaklon.contracts.media.DownloadRequest;
import com.instaklon.contracts.media.MediaGrpc;
import com.instaklon.contracts.media.SignedUrlsReply;
import com.instaklon.contracts.media.SignedUrlsRequest;
import com.instaklon.mediaservice.grpc.MediaGrpcService;
import com.instaklon.mediaservice.storage.MediaStorage;
import com.instaklon.mediaservice.storage.ObjectMissingException;
import com.instaklon.mediaservice.storage.StorageUnavailableException;
import com.instaklon.mediaservice.storage.StoredObject;
import io.grpc.ManagedChannel;
import io.grpc.Server;
import io.grpc.Status;
import io.grpc.StatusRuntimeException;
import io.grpc.inprocess.InProcessChannelBuilder;
import io.grpc.inprocess.InProcessServerBuilder;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;

import java.io.IOException;
import java.util.Optional;
import java.util.UUID;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.when;

import org.springframework.dao.DataAccessResourceFailureException;

/**
 * The service as the generated stub sees it, with no Spring, database or storage: what the implementation answers is
 * what libs/contracts promises, including the statuses of the failures a real S3 server cannot be made to produce.
 */
class MediaGrpcContractTest {

	private final MediaStorage storage = mock(MediaStorage.class);
	private final OwnershipRepository ownership = mock(OwnershipRepository.class);
	private Server server;
	private ManagedChannel channel;
	private MediaGrpc.MediaBlockingStub stub;

	@BeforeEach
	void start() throws IOException {
		String name = "media-contract-" + UUID.randomUUID();
		server = InProcessServerBuilder.forName(name).directExecutor()
				.addService(new MediaGrpcService(storage, ownership)).build().start();
		channel = InProcessChannelBuilder.forName(name).directExecutor().build();
		stub = MediaGrpc.newBlockingStub(channel);
	}

	@AfterEach
	void stop() {
		channel.shutdownNow();
		server.shutdownNow();
	}

	@Test
	void theImplementationServesExactlyTheCallsOfTheContract() {
		assertThat(new MediaGrpcService(storage, ownership).bindService().getServiceDescriptor().getName())
				.isEqualTo(MediaGrpc.SERVICE_NAME).isEqualTo("instaklon.media.Media");
		assertThat(MediaGrpc.getServiceDescriptor().getMethods()).extracting(method -> method.getBareMethodName())
				.containsExactlyInAnyOrder("Download", "GetSignedUrls", "CheckOwner");
	}

	@Test
	void downloadAnswersWithTheContentAndItsType() {
		when(storage.download("posts/a.png")).thenReturn(new StoredObject(new byte[] { 1, 2, 3 }, "image/png"));

		DownloadReply reply = stub.download(DownloadRequest.newBuilder().setKey("posts/a.png").build());

		assertThat(reply.getContent().toByteArray()).containsExactly(1, 2, 3);
		assertThat(reply.getContentType()).isEqualTo("image/png");
	}

	@Test
	void aMissingObjectIsNotFound() {
		when(storage.download("posts/gone.png")).thenThrow(new ObjectMissingException("posts/gone.png"));

		assertThatThrownBy(() -> stub.download(DownloadRequest.newBuilder().setKey("posts/gone.png").build()))
				.isInstanceOfSatisfying(StatusRuntimeException.class,
						e -> assertThat(e.getStatus().getCode()).isEqualTo(Status.Code.NOT_FOUND));
	}

	@Test
	void aStorageFailureIsUnavailableAndDoesNotLeakItsDetails() {
		when(storage.download("posts/a.png")).thenThrow(new StorageUnavailableException("connect to garage:3900 failed", null));

		assertThatThrownBy(() -> stub.download(DownloadRequest.newBuilder().setKey("posts/a.png").build()))
				.isInstanceOfSatisfying(StatusRuntimeException.class, e -> {
					assertThat(e.getStatus().getCode()).isEqualTo(Status.Code.UNAVAILABLE);
					assertThat(e.getStatus().getDescription()).doesNotContain("garage:3900");
				});
	}

	@Test
	void everyKeyGetsItsOwnUrl() {
		when(storage.presignedUrl("a")).thenReturn("http://x/a?sig");
		when(storage.presignedUrl("b")).thenReturn("http://x/b?sig");

		SignedUrlsReply reply = stub.getSignedUrls(SignedUrlsRequest.newBuilder().addKeys("a").addKeys("b").build());

		assertThat(reply.getUrlsMap()).containsEntry("a", "http://x/a?sig").containsEntry("b", "http://x/b?sig").hasSize(2);
	}

	@Test
	void anOwnedPhotoCarriesItsThumbnailKey() {
		when(ownership.thumbnailKeyIfOwnedBy("posts/a.png", 5L)).thenReturn(Optional.of("posts/thumbnails/a.jpg"));

		CheckOwnerReply reply = stub.checkOwner(CheckOwnerRequest.newBuilder().setMediaKey("posts/a.png").setUserId(5L).build());

		assertThat(reply.getOwned()).isTrue();
		assertThat(reply.getThumbnailKey()).isEqualTo("posts/thumbnails/a.jpg");
	}

	@Test
	void aPhotoNobodyOwnsIsNotOwned() {
		when(ownership.thumbnailKeyIfOwnedBy("posts/a.png", 5L)).thenReturn(Optional.empty());

		CheckOwnerReply reply = stub.checkOwner(CheckOwnerRequest.newBuilder().setMediaKey("posts/a.png").setUserId(5L).build());

		assertThat(reply.getOwned()).isFalse();
	}

	@Test
	void aSigningFailureIsUnavailableAndDoesNotLeakItsDetails() {
		when(storage.presignedUrl("a")).thenThrow(new StorageUnavailableException("secret-key problem at garage:3900", null));

		assertThatThrownBy(() -> stub.getSignedUrls(SignedUrlsRequest.newBuilder().addKeys("a").build()))
				.isInstanceOfSatisfying(StatusRuntimeException.class, e -> {
					assertThat(e.getStatus().getCode()).isEqualTo(Status.Code.UNAVAILABLE);
					assertThat(e.getStatus().getDescription()).doesNotContain("garage:3900").doesNotContain("secret");
				});
	}

	@Test
	void aDatabaseFailureIsUnavailableAndDoesNotLeakItsDetails() {
		when(ownership.thumbnailKeyIfOwnedBy("posts/a.png", 5L))
				.thenThrow(new DataAccessResourceFailureException("connection to postgres:5432 refused"));

		assertThatThrownBy(() -> stub.checkOwner(CheckOwnerRequest.newBuilder().setMediaKey("posts/a.png").setUserId(5L).build()))
				.isInstanceOfSatisfying(StatusRuntimeException.class, e -> {
					assertThat(e.getStatus().getCode()).isEqualTo(Status.Code.UNAVAILABLE);
					assertThat(e.getStatus().getDescription()).doesNotContain("postgres");
				});
	}

}
