
package com.rarchives.ripme.tst.ripper.rippers;

import java.io.IOException;
import java.lang.reflect.Field;
import java.lang.reflect.Method;
import java.net.URI;
import java.net.URISyntaxException;
import java.nio.file.Files;
import java.nio.file.Path;

import com.rarchives.ripme.ripper.rippers.RedditRipper;

import org.junit.jupiter.api.Assertions;
import org.junit.jupiter.api.Disabled;
import org.junit.jupiter.api.Tag;
import org.junit.jupiter.api.Test;
import org.mp4parser.muxer.Movie;
import org.mp4parser.muxer.container.mp4.MovieCreator;

public class RedditRipperTest extends RippersTest {

    @Test
    @Tag("flaky") // https://github.com/RipMeApp/ripme/issues/253
    public void testRedditSubredditRip() throws IOException, URISyntaxException {
        RedditRipper ripper = new RedditRipper(new URI("http://www.reddit.com/r/nsfw_oc").toURL());
        testRipper(ripper);
    }

    @Test
    @Tag("flaky") // https://github.com/RipMeApp/ripme/issues/253
    public void testRedditSubredditTopRip() throws IOException, URISyntaxException {
        RedditRipper ripper = new RedditRipper(new URI("http://www.reddit.com/r/nsfw_oc/top?t=all").toURL());
        testRipper(ripper);
    }

    @Test
    @Disabled
    public void testRedditPostRip() throws IOException, URISyntaxException {
        RedditRipper ripper = new RedditRipper(
                new URI("http://www.reddit.com/r/UnrealGirls/comments/1ziuhl/in_class_veronique_popa/").toURL());
        testRipper(ripper);
    }

    /**testRedditSubredditRip:19
     * GFYCAT TEST Tests a good GfycatURL (no "/gifs/detail")
     * 
     * @throws IOException
     */
    @Test
    @Tag("flaky")
    public void testRedditGfyGoodURL() throws IOException, URISyntaxException {
        RedditRipper ripper = new RedditRipper(
                new URI("https://www.reddit.com/r/bottesting/comments/7msozf/good_link/").toURL());
        testRipper(ripper);
    }

    @Test
    @Tag("flaky")
    public void testSelfPostRip() throws IOException, URISyntaxException {
        RedditRipper ripper = new RedditRipper(
                new URI("https://www.reddit.com/r/gonewildstories/comments/oz7d97/f_18_finally_having_a_normal_sex_life/").toURL()
        );
        testRipper(ripper);
    }

    @Test
    @Tag("flaky")
    public void testSelfPostAuthorRip() throws IOException, URISyntaxException {
        RedditRipper ripper = new RedditRipper(new URI("https://www.reddit.com/user/ickybabie_").toURL());
        testRipper(ripper);
    }

    /**
     * GFYCAT TEST Tests a Bad URL with the "/gifs/detail" inside.
     * 
     * @throws IOException
     */
    @Test
    @Tag("flaky")
    public void testRedditGfyBadURL() throws IOException, URISyntaxException {
        RedditRipper ripper = new RedditRipper(
                new URI("https://www.reddit.com/r/bottesting/comments/7msmhi/bad_link/").toURL());
        testRipper(ripper);
    }

    /**
     * GFYCAT TEST Tests a gfycat URL with the gifdeliverynetwork/redgifs hosted video
     *
     * @throws IOException
     */
    @Test
    public void testRedditGfycatRedirectURL() throws IOException, URISyntaxException {
        RedditRipper ripper = new RedditRipper(
                new URI("https://www.reddit.com/r/NSFW_GIF/comments/ennwsa/gorgeous_tits/").toURL());
    }

    /** Links in a comment are found in its HTML anchors, its plain text and the images posted in it, without duplicates. */
    @Test
    public void testGetCommentLinks() {
        org.json.JSONObject comment = new org.json.JSONObject()
                .put("body", "see https://i.imgur.com/abc\\_d.jpg, and [this](https://redgifs.com/watch/foo) ![img](xyz1)")
                .put("body_html", "&lt;div class=\"md\"&gt;&lt;p&gt;see &lt;a href=\"https://i.imgur.com/abc_d.jpg\"&gt;x&lt;/a&gt;, "
                        + "and &lt;a href=\"https://redgifs.com/watch/foo\"&gt;this&lt;/a&gt; "
                        + "&lt;a href=\"https://preview.redd.it/xyz1.png?width=640&amp;amp;s=a\"&gt;img&lt;/a&gt; "
                        + "&lt;a href=\"/r/pics\"&gt;r/pics&lt;/a&gt;&lt;/p&gt;&lt;/div&gt;")
                .put("media_metadata", new org.json.JSONObject()
                        .put("xyz1", new org.json.JSONObject().put("status", "valid").put("e", "Image").put("m", "image/png")
                                .put("s", new org.json.JSONObject().put("u", "https://preview.redd.it/xyz1.png?width=1080&amp;s=b")))
                        .put("anim2", new org.json.JSONObject().put("status", "valid").put("e", "AnimatedImage").put("m", "image/gif")
                                .put("s", new org.json.JSONObject().put("gif", "https://preview.redd.it/anim2.gif?width=320&amp;format=mp4&amp;s=c")))
                        .put("giphy|q", new org.json.JSONObject().put("status", "valid").put("e", "AnimatedImage")
                                .put("s", new org.json.JSONObject().put("gif", "https://i.giphy.com/media/q/giphy.gif"))));

        java.util.List<String> links = RedditRipper.getCommentLinks(comment);

        // Reddit uploads come back as the original files on i.redd.it, not the resized preview.redd.it copies
        Assertions.assertEquals(5, links.size(), links.toString());
        Assertions.assertTrue(links.contains("https://i.redd.it/xyz1.png"), links.toString());
        Assertions.assertTrue(links.contains("https://i.redd.it/anim2.gif"), links.toString());
        Assertions.assertTrue(links.contains("https://i.giphy.com/media/q/giphy.gif"), links.toString());
        Assertions.assertTrue(links.contains("https://i.imgur.com/abc_d.jpg"), links.toString());
        Assertions.assertTrue(links.contains("https://redgifs.com/watch/foo"), links.toString());
    }

    @Test
    public void testToOriginalImageURL() {
        Assertions.assertEquals("https://i.redd.it/abc123.jpeg",
                RedditRipper.toOriginalImageURL("https://preview.redd.it/abc123.jpeg?width=640&crop=smart&auto=webp&s=x"));
        Assertions.assertEquals("https://i.redd.it/k9x2mq.png",
                RedditRipper.toOriginalImageURL("https://preview.redd.it/my-cat-photo-v0-k9x2mq.png?width=1080&format=png&auto=webp&s=y"));
        // a title without the -v0- id marker can't be mapped safely: left as is
        Assertions.assertEquals("https://preview.redd.it/some-title.png?width=640",
                RedditRipper.toOriginalImageURL("https://preview.redd.it/some-title.png?width=640"));
        // link previews of other sites and non-Reddit links are untouched
        Assertions.assertEquals("https://external-preview.redd.it/x.jpg?s=1",
                RedditRipper.toOriginalImageURL("https://external-preview.redd.it/x.jpg?s=1"));
        Assertions.assertEquals("https://i.imgur.com/a.jpg", RedditRipper.toOriginalImageURL("https://i.imgur.com/a.jpg"));
    }

    @Test
    @Tag("flaky")
    public void testRedditGallery() throws IOException, URISyntaxException {
        RedditRipper ripper = new RedditRipper(
                new URI("https://www.reddit.com/gallery/hrrh23").toURL());
        testRipper(ripper);
    }

    /**
     * Regression test for #219 (ripmeapp2/ripme): v.redd.it videos with a
     * separate audio track were downloaded silently (no audio muxed in).
     * Drives the actual (private) manifest-parsing and download/mux methods
     * via reflection against a real, known-to-have-audio v.redd.it post, and
     * verifies the muxed output actually contains both a video and an audio
     * track.
     */
    @Test
    @Tag("flaky")
    public void testRedditVideoAudioMux() throws Exception {
        RedditRipper ripper = new RedditRipper(new URI("https://www.reddit.com/r/test/").toURL());
        ripper.setup();

        Class<?> manifestClass = Class.forName("com.rarchives.ripme.ripper.rippers.RedditRipper$RedditVideoManifest");

        Method parseMethod = RedditRipper.class.getDeclaredMethod("parseRedditVideoMPD", String.class);
        parseMethod.setAccessible(true);
        Object manifest = parseMethod.invoke(ripper, "https://v.redd.it/ygd513q4brhe1");
        Assertions.assertNotNull(manifest, "Failed to parse DASH manifest");

        Field audioField = manifestClass.getDeclaredField("audioURL");
        audioField.setAccessible(true);
        Assertions.assertNotNull(audioField.get(manifest), "Expected an audio track in the manifest");

        Path outputPath = Files.createTempFile("ripme-test-reddit-video-", ".mp4");
        try {
            Method downloadMethod = RedditRipper.class.getDeclaredMethod("downloadRedditVideo", manifestClass, Path.class);
            downloadMethod.setAccessible(true);
            downloadMethod.invoke(ripper, manifest, outputPath);

            Assertions.assertTrue(Files.exists(outputPath) && Files.size(outputPath) > 0,
                    "Muxed output file was not created");

            Movie movie = MovieCreator.build(outputPath.toAbsolutePath().toString());
            boolean hasVideo = movie.getTracks().stream().anyMatch(t -> "vide".equals(t.getHandler()));
            boolean hasAudio = movie.getTracks().stream().anyMatch(t -> "soun".equals(t.getHandler()));
            Assertions.assertTrue(hasVideo, "Muxed file is missing a video track");
            Assertions.assertTrue(hasAudio, "Muxed file is missing an audio track");
        } finally {
            Files.deleteIfExists(outputPath);
        }
    }
}
