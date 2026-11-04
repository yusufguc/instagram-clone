package com.instaklon;

import com.instaklon.media.MediaService;
import com.instaklon.post.PostService;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.mock.web.MockMultipartFile;

import javax.imageio.ImageIO;
import java.awt.image.BufferedImage;
import java.io.ByteArrayOutputStream;
import java.util.List;
import java.util.Set;
import java.util.stream.Collectors;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

/**
 * The photo goes to object storage before the post is saved, and storage cannot be rolled back. When saving the
 * post fails, what was uploaded is left behind unless the failure cleans up after itself.
 */
class MediaOrphansIntegrationTest extends IntegrationTestBase {

	@Autowired
	PostService postService;

	@Autowired
	MediaService mediaService;

	private static MockMultipartFile png() throws Exception {
		ByteArrayOutputStream out = new ByteArrayOutputStream();
		ImageIO.write(new BufferedImage(10, 10, BufferedImage.TYPE_INT_RGB), "png", out);
		return new MockMultipartFile("image", "t.png", "image/png", out.toByteArray());
	}

	private Set<String> storedKeys() {
		return mediaService.list().stream().map(MediaService.StoredObject::key).collect(Collectors.toSet());
	}

	@Test
	void aPostThatCannotBeSavedLeavesNoUploadedFilesBehind() throws Exception {
		Set<String> before = storedKeys();

		// no such user: the upload succeeds, then the insert is refused by the foreign key
		assertThatThrownBy(() -> postService.createPost(987_654_321L, "never saved", png())).isInstanceOf(RuntimeException.class);

		Set<String> leaked = storedKeys();
		leaked.removeAll(before);
		assertThat(leaked).as("files uploaded for a post that was never saved").isEmpty();
	}

}
