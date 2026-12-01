package com.instaklon.mediaservice;

import org.testcontainers.containers.GenericContainer;
import org.testcontainers.containers.wait.strategy.Wait;
import org.testcontainers.images.builder.Transferable;
import org.testcontainers.utility.DockerImageName;

import java.io.IOException;
import java.time.Duration;

/**
 * The same Garage image the compose stack runs, with one bucket and two keys, set up the way scripts/setup-garage.sh
 * does it: a read-write key (the one media-service runs with, and the tests use it to put objects there) and a read-only
 * key (for the tests that need a client that cannot write).
 */
final class GarageContainer extends GenericContainer<GarageContainer> {

	static final String BUCKET = "test-media";
	static final String WRITE_KEY_ID = "GK0123456789abcdef01234567";
	static final String WRITE_SECRET = "a1b2c3d4e5f60718293a4b5c6d7e8f90a1b2c3d4e5f60718293a4b5c6d7e8f90";
	static final String READ_KEY_ID = "GKfedcba9876543210fedcba98";
	static final String READ_SECRET = "0f9e8d7c6b5a49382716f5e4d3c2b1a00f9e8d7c6b5a49382716f5e4d3c2b1a0";

	private static final String CONFIG = """
			metadata_dir = "/var/lib/garage/meta"
			data_dir = "/var/lib/garage/data"
			db_engine = "sqlite"
			replication_factor = 1
			rpc_bind_addr = "[::]:3901"
			rpc_public_addr = "127.0.0.1:3901"
			rpc_secret = "71901ca8a4713d9f1acf924ab63f7afd34ea5e7083d78ab5e1cd4173a81331bf"
			[s3_api]
			s3_region = "garage"
			api_bind_addr = "[::]:3900"
			[admin]
			api_bind_addr = "[::]:3903"
			admin_token = "e980033e78f4f39a34afadc1144e2b8455062bd48a987ea29e42feb68f8fa64c"
			""";

	GarageContainer() {
		super(DockerImageName.parse("dxflrs/garage:v1.0.1"));
		withExposedPorts(3900);
		withCopyToContainer(Transferable.of(CONFIG), "/etc/garage.toml");
		// The image holds only the garage binary: there is no shell to probe the port with.
		waitingFor(Wait.forListeningPort().withStartupTimeout(Duration.ofSeconds(60)));
	}

	@Override
	public void start() {
		super.start();
		try {
			String nodeId = nodeId();
			garage("layout", "assign", "-z", "dc1", "-c", "1G", nodeId);
			garage("layout", "apply", "--version", "1");
			garage("bucket", "create", BUCKET);
			garage("key", "import", WRITE_KEY_ID, WRITE_SECRET, "-n", "test-writer", "--yes");
			garage("key", "import", READ_KEY_ID, READ_SECRET, "-n", "test-reader", "--yes");
			garage("bucket", "allow", "--read", "--write", BUCKET, "--key", WRITE_KEY_ID);
			garage("bucket", "allow", "--read", BUCKET, "--key", READ_KEY_ID);
		}
		catch (IOException e) {
			throw new IllegalStateException("could not set Garage up", e);
		}
		catch (InterruptedException e) {
			Thread.currentThread().interrupt();
			throw new IllegalStateException(e);
		}
	}

	String s3Url() {
		return "http://" + getHost() + ":" + getMappedPort(3900);
	}

	private String nodeId() throws IOException, InterruptedException {
		// "garage status" fails until the node's RPC server is up.
		for (int attempt = 0; attempt < 60; attempt++) {
			ExecResult status = execInContainer("/garage", "status");
			if (status.getExitCode() == 0) {
				for (String line : status.getStdout().split("\n")) {
					if (line.matches("^[0-9a-f]{16}\\s.*")) {
						return line.substring(0, 16);
					}
				}
			}
			Thread.sleep(500);
		}
		throw new IllegalStateException("Garage did not report its node id");
	}

	private void garage(String... args) throws IOException, InterruptedException {
		String[] command = new String[args.length + 1];
		command[0] = "/garage";
		System.arraycopy(args, 0, command, 1, args.length);
		ExecResult result = execInContainer(command);
		if (result.getExitCode() != 0) {
			throw new IllegalStateException("garage " + String.join(" ", args) + " failed: " + result.getStderr());
		}
	}

}
