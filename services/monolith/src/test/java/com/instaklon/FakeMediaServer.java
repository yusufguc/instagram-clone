package com.instaklon;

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
import java.util.concurrent.CopyOnWriteArrayList;
import java.util.concurrent.atomic.AtomicInteger;

/**
 * A stand-in for media-service: a real gRPC server on a free local port that signs whatever keys it is asked for, records
 * every GetSignedUrls request that reaches it, and can be told to fail or to be slow.
 */
class FakeMediaServer extends MediaGrpc.MediaImplBase {

	final AtomicInteger signedUrlsCalls = new AtomicInteger();
	/** The keys of each GetSignedUrls request, in the order the requests arrived. */
	final List<List<String>> requestedKeys = new CopyOnWriteArrayList<>();
	/** The {@code traceparent} header of each call (null when the call had none), in the order they arrived. */
	final List<String> traceparents = new CopyOnWriteArrayList<>();

	/** When set, every call fails with this status. */
	volatile Status failWith;
	/** Every call waits this long before it answers. */
	volatile long delayMillis;

	private Server server;

	int start() throws IOException {
		ServerInterceptor recordTraceparent = new ServerInterceptor() {
			@Override
			public <Q, R> ServerCall.Listener<Q> interceptCall(ServerCall<Q, R> call, Metadata headers, ServerCallHandler<Q, R> next) {
				traceparents.add(headers.get(Metadata.Key.of("traceparent", Metadata.ASCII_STRING_MARSHALLER)));
				return next.startCall(call, headers);
			}
		};
		server = NettyServerBuilder.forAddress(new InetSocketAddress("127.0.0.1", 0))
				.addService(ServerInterceptors.intercept(this, recordTraceparent)).build().start();
		return server.getPort();
	}

	void reset() {
		failWith = null;
		delayMillis = 0;
		signedUrlsCalls.set(0);
		requestedKeys.clear();
		traceparents.clear();
	}

	static String urlFor(String key) {
		return "http://garage.test/instaklon-media/" + key + "?signature=fake";
	}

	@Override
	public void getSignedUrls(SignedUrlsRequest request, StreamObserver<SignedUrlsReply> out) {
		signedUrlsCalls.incrementAndGet();
		requestedKeys.add(List.copyOf(request.getKeysList()));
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
