package com.instaklon;

import com.instaklon.contracts.media.CheckOwnerReply;
import com.instaklon.contracts.media.CheckOwnerRequest;
import com.instaklon.contracts.media.MediaGrpc;
import com.instaklon.contracts.media.SignedUrlsReply;
import com.instaklon.contracts.media.SignedUrlsRequest;
import io.grpc.Context;
import io.grpc.Contexts;
import io.grpc.Metadata;
import io.grpc.Server;
import io.grpc.ServerCall;
import io.grpc.ServerCallHandler;
import io.grpc.ServerInterceptor;
import io.grpc.ServerInterceptors;
import io.grpc.Status;
import io.grpc.netty.NettyServerBuilder;
import io.grpc.stub.StreamObserver;

import java.io.IOException;
import java.net.InetSocketAddress;
import java.util.List;
import java.util.concurrent.CopyOnWriteArrayList;
import java.util.concurrent.atomic.AtomicInteger;

/**
 * A stand-in for media-service: a real gRPC server on a free local port that signs whatever keys it is asked for, answers
 * CheckOwner as it is told to, records every GetSignedUrls and CheckOwner request that reaches it, and can be told to fail
 * or to be slow.
 */
class FakeMediaServer extends MediaGrpc.MediaImplBase {

	final AtomicInteger signedUrlsCalls = new AtomicInteger();
	/**
	 * Requests for the start-up warm-up key. They are counted here and nowhere else (and never reset), because the warm-up is
	 * asynchronous and may land after a test's {@link #reset()}.
	 */
	final AtomicInteger warmupCalls = new AtomicInteger();
	/** The keys of each GetSignedUrls request, in the order the requests arrived. */
	final List<List<String>> requestedKeys = new CopyOnWriteArrayList<>();
	final AtomicInteger checkOwnerCalls = new AtomicInteger();
	/** Same as {@link #warmupCalls}, for the CheckOwner warm-up (media key "warmup", user 0). */
	final AtomicInteger checkOwnerWarmupCalls = new AtomicInteger();
	/** The media key and user id of each CheckOwner request, in the order they arrived. */
	final List<String> checkedOwners = new CopyOnWriteArrayList<>();
	/** The {@code traceparent} header of each CheckOwner call. */
	final List<String> checkOwnerTraceparents = new CopyOnWriteArrayList<>();
	/** What CheckOwner answers: owned or not. */
	volatile boolean owned = true;
	/** The thumbnail key an owned answer carries; when null, the media key with ".thumb.jpg" appended. */
	volatile String thumbnailKey;

	/** The {@code traceparent} header of each call (null when the call had none), in the order they arrived. */
	final List<String> traceparents = new CopyOnWriteArrayList<>();

	/** When set, every call fails with this status. */
	volatile Status failWith;
	/** Every call waits this long before it answers. */
	volatile long delayMillis;

	private static final Context.Key<String> TRACEPARENT = Context.key("traceparent");

	private Server server;

	int start() throws IOException {
		return start(0);
	}

	int start(int port) throws IOException {
		ServerInterceptor recordTraceparent = new ServerInterceptor() {
			@Override
			public <Q, R> ServerCall.Listener<Q> interceptCall(ServerCall<Q, R> call, Metadata headers, ServerCallHandler<Q, R> next) {
				// Recorded by the handler, which knows whether this is the warm-up call.
				String traceparent = headers.get(Metadata.Key.of("traceparent", Metadata.ASCII_STRING_MARSHALLER));
				return Contexts.interceptCall(Context.current().withValue(TRACEPARENT, traceparent), call, headers, next);
			}
		};
		server = NettyServerBuilder.forAddress(new InetSocketAddress("127.0.0.1", port))
				.addService(ServerInterceptors.intercept(this, recordTraceparent)).build().start();
		return server.getPort();
	}

	void stop() {
		if (server != null) {
			server.shutdownNow();
		}
	}

	void reset() {
		failWith = null;
		delayMillis = 0;
		owned = true;
		thumbnailKey = null;
		checkOwnerCalls.set(0);
		checkedOwners.clear();
		checkOwnerTraceparents.clear();
		signedUrlsCalls.set(0);
		requestedKeys.clear();
		traceparents.clear();
	}

	static String urlFor(String key) {
		return "http://garage.test/instaklon-media/" + key + "?signature=fake";
	}

	@Override
	public void checkOwner(CheckOwnerRequest request, StreamObserver<CheckOwnerReply> out) {
		if (request.getMediaKey().equals("warmup")) {
			checkOwnerWarmupCalls.incrementAndGet();
		}
		else {
			checkOwnerCalls.incrementAndGet();
			checkedOwners.add(request.getMediaKey() + "|" + request.getUserId());
			checkOwnerTraceparents.add(TRACEPARENT.get());
		}
		if (delayMillis > 0) {
			try {
				Thread.sleep(delayMillis);
			}
			catch (InterruptedException e) {
				Thread.currentThread().interrupt();
			}
		}
		Status failure = failWith;
		if (failure != null) {
			out.onError(failure.asRuntimeException());
			return;
		}
		CheckOwnerReply.Builder reply = CheckOwnerReply.newBuilder().setOwned(owned);
		if (owned) {
			reply.setThumbnailKey(thumbnailKey != null ? thumbnailKey : request.getMediaKey() + ".thumb.jpg");
		}
		out.onNext(reply.build());
		out.onCompleted();
	}

	@Override
	public void getSignedUrls(SignedUrlsRequest request, StreamObserver<SignedUrlsReply> out) {
		if (request.getKeysList().equals(List.of("warmup"))) {
			warmupCalls.incrementAndGet();
		}
		else {
			signedUrlsCalls.incrementAndGet();
			requestedKeys.add(List.copyOf(request.getKeysList()));
			traceparents.add(TRACEPARENT.get());
		}
		if (delayMillis > 0) {
			try {
				Thread.sleep(delayMillis);
			}
			catch (InterruptedException e) {
				Thread.currentThread().interrupt();
			}
		}
		Status failure = failWith;
		if (failure != null) {
			out.onError(failure.asRuntimeException());
			return;
		}
		SignedUrlsReply.Builder reply = SignedUrlsReply.newBuilder();
		request.getKeysList().forEach(key -> reply.putUrls(key, urlFor(key)));
		out.onNext(reply.build());
		out.onCompleted();
	}

}
