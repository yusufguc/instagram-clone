package com.instaklon.moderationservice;

import com.google.protobuf.ByteString;
import com.instaklon.contracts.media.DownloadReply;
import com.instaklon.contracts.media.DownloadRequest;
import com.instaklon.contracts.media.MediaGrpc;
import com.instaklon.contracts.media.SignedUrlsReply;
import com.instaklon.contracts.media.SignedUrlsRequest;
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
import java.util.Map;
import java.util.concurrent.ConcurrentHashMap;
import java.util.concurrent.CopyOnWriteArrayList;
import java.util.concurrent.atomic.AtomicInteger;

/**
 * A stand-in for media-service: a real gRPC server on a free local port that serves the photos put into it, counts the
 * requests that reach it, and can be told to fail or to be slow. An "image" is a byte array whose first byte is the
 * score in percent (see {@link TestBeans}).
 */
class FakeMediaServer extends MediaGrpc.MediaImplBase {

	private final Map<String, byte[]> objects = new ConcurrentHashMap<>();
	final AtomicInteger downloadCalls = new AtomicInteger();
	final AtomicInteger signedUrlsCalls = new AtomicInteger();
	/** The number of keys in each GetSignedUrls request, in the order they arrived. */
	final List<Integer> signedUrlsKeyCounts = new CopyOnWriteArrayList<>();

	/** The {@code traceparent} header of each Download call (null when the call had none), in the order they arrived. */
	final List<String> downloadTraceparents = new CopyOnWriteArrayList<>();

	/** When set, every call fails with this status. */
	volatile Status failWith;
	/** Every call waits this long before it answers. */
	volatile long delayMillis;

	private Server server;

	int start() throws IOException {
		ServerInterceptor recordTraceparent = new ServerInterceptor() {
			@Override
			public <Q, R> ServerCall.Listener<Q> interceptCall(ServerCall<Q, R> call, Metadata headers, ServerCallHandler<Q, R> next) {
				if (call.getMethodDescriptor().getBareMethodName().equals("Download")) {
					downloadTraceparents.add(headers.get(Metadata.Key.of("traceparent", Metadata.ASCII_STRING_MARSHALLER)));
				}
				return next.startCall(call, headers);
			}
		};
		server = NettyServerBuilder.forAddress(new InetSocketAddress("127.0.0.1", 0))
				.addService(ServerInterceptors.intercept(this, recordTraceparent)).build().start();
		return server.getPort();
	}

	void put(String key, int scorePercent) {
		objects.put(key, new byte[] { (byte) scorePercent });
	}

	void reset() {
		failWith = null;
		delayMillis = 0;
		downloadCalls.set(0);
		signedUrlsCalls.set(0);
		signedUrlsKeyCounts.clear();
		downloadTraceparents.clear();
	}

	static String urlFor(String key) {
		return "http://garage.test/instaklon-media/" + key + "?signature=fake";
	}

	@Override
	public void download(DownloadRequest request, StreamObserver<DownloadReply> out) {
		downloadCalls.incrementAndGet();
		if (!proceed(out)) {
			return;
		}
		byte[] bytes = objects.get(request.getKey());
		if (bytes == null) {
			out.onError(Status.NOT_FOUND.withDescription("no such object").asRuntimeException());
			return;
		}
		out.onNext(DownloadReply.newBuilder().setContent(ByteString.copyFrom(bytes)).setContentType("image/png").build());
		out.onCompleted();
	}

	@Override
	public void getSignedUrls(SignedUrlsRequest request, StreamObserver<SignedUrlsReply> out) {
		signedUrlsCalls.incrementAndGet();
		signedUrlsKeyCounts.add(request.getKeysCount());
		if (!proceed(out)) {
			return;
		}
		SignedUrlsReply.Builder reply = SignedUrlsReply.newBuilder();
		request.getKeysList().forEach(key -> reply.putUrls(key, urlFor(key)));
		out.onNext(reply.build());
		out.onCompleted();
	}

	private boolean proceed(StreamObserver<?> out) {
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
			return false;
		}
		return true;
	}

}
