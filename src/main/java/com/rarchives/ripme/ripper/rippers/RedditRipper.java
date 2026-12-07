package com.rarchives.ripme.ripper.rippers;

import static j2html.TagCreator.a;
import static j2html.TagCreator.body;
import static j2html.TagCreator.br;
import static j2html.TagCreator.div;
import static j2html.TagCreator.h1;
import static j2html.TagCreator.head;
import static j2html.TagCreator.iff;
import static j2html.TagCreator.rawHtml;
import static j2html.TagCreator.script;
import static j2html.TagCreator.span;
import static j2html.TagCreator.style;
import static j2html.TagCreator.title;

import java.io.BufferedInputStream;
import java.io.IOException;
import java.io.InputStream;
import java.io.OutputStream;
import java.net.HttpURLConnection;
import java.net.MalformedURLException;
import java.net.URI;
import java.net.URISyntaxException;
import java.net.URL;
import java.nio.channels.FileChannel;
import java.nio.file.Files;
import java.nio.file.Path;
import java.nio.file.StandardCopyOption;
import java.nio.file.StandardOpenOption;
import java.util.ArrayList;
import java.util.Date;
import java.util.HashSet;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Set;
import java.util.regex.Matcher;
import java.util.regex.Pattern;

import org.apache.logging.log4j.LogManager;
import org.apache.logging.log4j.Logger;
import org.json.JSONArray;
import org.json.JSONException;
import org.json.JSONObject;
import org.json.JSONTokener;
import org.jsoup.Jsoup;
import org.jsoup.nodes.Element;
import org.jsoup.parser.Parser;
import org.mp4parser.Container;
import org.mp4parser.muxer.Movie;
import org.mp4parser.muxer.Track;
import org.mp4parser.muxer.builder.DefaultMp4Builder;
import org.mp4parser.muxer.container.mp4.MovieCreator;

import com.rarchives.ripme.ripper.AlbumRipper;
import com.rarchives.ripme.ripper.RipUrlId;
import com.rarchives.ripme.ui.RipStatusMessage;
import com.rarchives.ripme.ui.UpdateUtils;
import com.rarchives.ripme.utils.Http;
import com.rarchives.ripme.utils.RipUtils;
import com.rarchives.ripme.utils.Utils;

import j2html.TagCreator;
import j2html.tags.ContainerTag;
import j2html.tags.specialized.DivTag;

public class RedditRipper extends AlbumRipper {

    private static final Logger logger = LogManager.getLogger(RedditRipper.class);

    public RedditRipper(URL url) throws IOException {
        super(url);
    }

    private static final String HOST   = "reddit";
    private static final String DOMAIN = "reddit.com";

    private static final String REDDIT_USER_AGENT = "RipMe:github.com/RipMeApp/ripme:" + UpdateUtils.getThisJarVersion() + " (by /u/metaprime and /u/ineedmorealts)";

    private static final int SLEEP_TIME = 2000;

    //private static final String USER_AGENT = "ripme by /u/4_pr0n github.com/4pr0n/ripme";

    private long lastRequestTime = 0;

    /** Bare links in comment text (the comment's HTML anchors are read as well). */
    private static final Pattern COMMENT_URL = Pattern.compile("https?://[^\\s<>\"'\\[\\]()]+");

    /** Fullname (t3_xxx) of the post whose comments are being read, needed to load collapsed comments. */
    private String currentLinkId = null;
    /** Requests made so far in this rip to load collapsed ("load more" / "continue this thread") comments. */
    private int moreCommentRequests = 0;
    /** Comments already read in this rip (collapsed batches can overlap) and comment links already handed off. */
    private final Set<String> seenComments = new HashSet<>();
    private final Set<String> seenCommentLinks = new HashSet<>();

    private static boolean ripCommentLinks() {
        return Utils.getConfigBoolean("reddit.rip_comment_links", true);
    }

    private Boolean shouldAddURL() {
        return (alreadyDownloadedUrls >= Utils.getConfigInteger("history.end_rip_after_already_seen", 1000000000) && !isThisATest());
    }

    @Override
    public boolean canRip(URL url) {
        return url.getHost().endsWith(DOMAIN);
    }

    @Override
    public URL sanitizeURL(URL url) throws MalformedURLException, URISyntaxException {
        String u = url.toExternalForm();
        // Strip '/u/' from URL
        u = u.replaceAll("reddit\\.com/u/", "reddit.com/user/");
        return new URI(u).toURL();
    }

    private URL getJsonURL(URL url) throws MalformedURLException, URISyntaxException {
        // Convert gallery to post link and append ".json"
        Pattern p = Pattern.compile("^https?://[a-zA-Z0-9.]{0,4}reddit\\.com/gallery/([a-zA-Z0-9]+).*$");
        Matcher m = p.matcher(url.toExternalForm());
        if (m.matches()) {
            return new URI("https://reddit.com/" +m.group(m.groupCount())+ ".json").toURL();
        }

        // Append ".json" to URL in appropriate location.
        String result = url.getProtocol() + "://" + url.getHost() + url.getPath() + ".json";
        if (url.getQuery() != null) {
            result += "?" + url.getQuery();
        }
        return new URI(result).toURL();
    }

    @Override
    public void rip() throws IOException {
        try {
            URL jsonURL = getJsonURL(this.url);
            while (true) {
                if (shouldAddURL()) {
                    sendUpdate(RipStatusMessage.STATUS.DOWNLOAD_COMPLETE_HISTORY, "Already seen the last " + alreadyDownloadedUrls + " images ending rip");
                    break;
                }
                jsonURL = getAndParseAndReturnNext(jsonURL);
                if (jsonURL == null || isThisATest() || isStopped()) {
                    break;
                }
            }
        } catch (URISyntaxException e) {
            new IOException(e.getMessage());
        }
        waitForRipperThreads();
    }



    private URL getAndParseAndReturnNext(URL url) throws IOException, URISyntaxException {
        JSONArray jsonArray = getJsonArrayFromURL(url), children;
        JSONObject json, data;
        URL nextURL = null;
        for (int i = 0; i < jsonArray.length(); i++) {
            json = jsonArray.getJSONObject(i);
            if (!json.has("data")) {
                continue;
            }
            data = json.getJSONObject("data");
            if (!data.has("children")) {
                continue;
            }
            children = data.getJSONArray("children");
            for (int j = 0; j < children.length(); j++) {
                try {
                    parseJsonChild(children.getJSONObject(j));

                    if (children.getJSONObject(j).getString("kind").equals("t3") &&
                            children.getJSONObject(j).getJSONObject("data").getBoolean("is_self")
                    ) {
                        URL selfPostURL = new URI(children.getJSONObject(j).getJSONObject("data").getString("url")).toURL();
                        System.out.println(selfPostURL.toExternalForm());
                        saveText(getJsonArrayFromURL(getJsonURL(selfPostURL)));
                    }
                } catch (Exception e) {
                    logger.debug("at index " + i + ", for this data: "  + data.toString() + e);
                }
            }
            if (data.has("after") && !data.isNull("after")) {
                String nextURLString = Utils.stripURLParameter(url.toExternalForm(), "after");
                if (nextURLString.contains("?")) {
                    nextURLString = nextURLString.concat("&after=" + data.getString("after"));
                }
                else {
                    nextURLString = nextURLString.concat("?after=" + data.getString("after"));
                }
                nextURL = new URI(nextURLString).toURL();
            }
        }

        // Wait to avoid rate-limiting against reddit's API
        try {
            Thread.sleep(2000);
        } catch (InterruptedException e) {
            logger.warn("Interrupted while sleeping", e);
        }
        return nextURL;
    }

    /**
     * Gets a representation of the specified reddit page as a JSONArray using the reddit API
     * @param url The url of the desired page
     * @return A JSONArray object representation of the desired page
     * @throws IOException If no response is received from the url
     */
    private JSONArray getJsonArrayFromURL(URL url) throws IOException {
        // Wait 2 seconds before the next request
        long timeDiff = System.currentTimeMillis() - lastRequestTime;
        if (timeDiff < SLEEP_TIME) {
            try {
                Thread.sleep(SLEEP_TIME - timeDiff);
            } catch (InterruptedException e) {
                logger.warn("[!] Interrupted while waiting to load next page", e);
                return new JSONArray();
            }
        }
        lastRequestTime = System.currentTimeMillis();

        String jsonString = Http.url(url)
                                .ignoreContentType()
                                .userAgent(REDDIT_USER_AGENT)
                                .response()
                                .body();

        Object jsonObj = new JSONTokener(jsonString).nextValue();
        JSONArray jsonArray = new JSONArray();
        if (jsonObj instanceof JSONObject) {
            jsonArray.put(jsonObj);
        } else if (jsonObj instanceof JSONArray) {
            jsonArray = (JSONArray) jsonObj;
        } else {
            logger.warn("[!] Unable to parse JSON: " + jsonString);
        }
        return jsonArray;
    }

    /**
     * Turns child JSONObject's into usable URLs and hands them off for further processing
     * Performs filtering checks based on the reddit.
     * Only called from getAndParseAndReturnNext() while parsing the JSONArray returned from reddit's API
     * @param child The child to process
     */
    private void parseJsonChild(JSONObject child) {
        String kind = child.getString("kind");
        JSONObject data = child.getJSONObject("data");
        boolean commentLinks = ripCommentLinks();

        if (kind.equals("more")) {
            // Collapsed comments: "load more comments" or "continue this thread"
            if (commentLinks) {
                loadMoreComments(data);
            }
            return;
        }
        if (commentLinks && kind.equals("t1") && !seenComments.add(data.optString("name", data.optString("id")))) {
            return; // already read, e.g. returned again by a collapsed-comments request
        }

        //Upvote filtering
        boolean inScoreRange = true;
        if (Utils.getConfigBoolean("reddit.rip_by_upvote", false)){
            int score = data.getInt("score");
            int maxScore = Utils.getConfigInteger("reddit.max_upvotes", Integer.MAX_VALUE);
            int minScore = Utils.getConfigInteger("reddit.min_upvotes", Integer.MIN_VALUE);

            if (score > maxScore || score < minScore) {

                String message = "Skipping post with score outside specified range of " + minScore + " to " + maxScore;
                sendUpdate(RipStatusMessage.STATUS.DOWNLOAD_WARN, message);
                if (!commentLinks || !kind.equals("t1")) {
                    return; //Outside specified range, do not download
                }
                inScoreRange = false; // skip this comment's links, but still read its replies
            }
        }

        if (kind.equals("t1")) {
            // Comment
            if (!commentLinks) {
                handleBody(data.getString("body"), data.getString("id"), "");
                return;
            }
            if (currentLinkId == null && data.has("link_id")) {
                currentLinkId = data.getString("link_id");
            }
            if (inScoreRange) {
                for (String link : getCommentLinks(data)) {
                    if (seenCommentLinks.add(link)) {
                        handleURL(link, data.getString("id"), "");
                    }
                }
            }
            parseReplies(data);
        }
        else if (kind.equals("t3")) {
            // post
            currentLinkId = data.optString("name", currentLinkId);
            if (data.getBoolean("is_self")) {
                // TODO Parse self text
                handleBody(data.getString("selftext"), data.getString("id"), data.getString("title"));
            } else if (!data.isNull("gallery_data") && !data.isNull("media_metadata")) {
                handleGallery(data.getJSONObject("gallery_data").getJSONArray("items"), data.getJSONObject("media_metadata"), data.getString("id"), data.getString("title"));
            } else {
                // Get link
                handleURL(data.getString("url"), data.getString("id"), data.getString("title"));
            }
            parseReplies(data);
        }
    }

    /** Reads the replies nested under a post or comment, if Reddit included them. */
    private void parseReplies(JSONObject data) {
        if (!(data.has("replies") && data.get("replies") instanceof JSONObject)) {
            return;
        }
        JSONArray replies = data.getJSONObject("replies")
                                .getJSONObject("data")
                                .getJSONArray("children");
        for (int i = 0; i < replies.length() && !isStopped(); i++) {
            try {
                parseJsonChild(replies.getJSONObject(i));
            } catch (Exception e) {
                logger.debug("Skipping reply " + i + " of " + data.optString("name") + ": " + e);
            }
        }
    }

    /** Counts one more collapsed-comments request against reddit.comments.max_more_requests; false once the limit is reached. */
    private boolean takeMoreCommentsRequest() {
        int max = Utils.getConfigInteger("reddit.comments.max_more_requests", 50);
        if (moreCommentRequests >= max || isStopped()) {
            if (moreCommentRequests == max) {
                moreCommentRequests++; // warn only once
                sendUpdate(RipStatusMessage.STATUS.DOWNLOAD_WARN, "Not loading more collapsed comments: reached reddit.comments.max_more_requests = " + max);
            }
            return false;
        }
        moreCommentRequests++;
        return true;
    }

    /**
     * Loads collapsed comments so the links in them are downloaded too.
     * A "more" object either lists the ids of hidden comments ("load more comments"), which are fetched in batches of
     * 100 from /api/morechildren, or lists none ("continue this thread"), in which case the parent comment's own page
     * is loaded and its replies are read.
     */
    private void loadMoreComments(JSONObject more) {
        if (currentLinkId == null || !currentLinkId.startsWith("t3_")) {
            return;
        }
        try {
            JSONArray ids = more.optJSONArray("children");
            if (ids == null || ids.length() == 0) {
                String parent = more.optString("parent_id", "");
                if (!parent.startsWith("t1_") || !takeMoreCommentsRequest()) {
                    return;
                }
                URL threadURL = new URI("https://www.reddit.com/comments/" + currentLinkId.substring(3)
                        + "/_/" + parent.substring(3) + ".json").toURL();
                JSONArray page = getJsonArrayFromURL(threadURL);
                if (page.length() < 2) {
                    return;
                }
                JSONArray children = page.getJSONObject(1).getJSONObject("data").getJSONArray("children");
                for (int i = 0; i < children.length(); i++) {
                    JSONObject c = children.getJSONObject(i);
                    if (parent.equals(c.getJSONObject("data").optString("name"))) {
                        parseReplies(c.getJSONObject("data")); // the parent itself was read already
                    } else {
                        parseJsonChild(c);
                    }
                }
                return;
            }
            for (int start = 0; start < ids.length(); start += 100) {
                if (!takeMoreCommentsRequest()) {
                    return;
                }
                List<String> batch = new ArrayList<>();
                for (int i = start; i < Math.min(start + 100, ids.length()); i++) {
                    batch.add(ids.getString(i));
                }
                URL moreURL = new URI("https://www.reddit.com/api/morechildren.json?api_type=json&link_id="
                        + currentLinkId + "&children=" + String.join(",", batch)).toURL();
                JSONArray things = getJsonArrayFromURL(moreURL).getJSONObject(0)
                        .getJSONObject("json").getJSONObject("data").getJSONArray("things");
                for (int i = 0; i < things.length() && !isStopped(); i++) {
                    try {
                        parseJsonChild(things.getJSONObject(i));
                    } catch (Exception e) {
                        logger.debug("Skipping collapsed comment " + i + ": " + e);
                    }
                }
            }
        } catch (IOException | URISyntaxException | JSONException e) {
            logger.warn("[!] Could not load collapsed comments under " + more.optString("parent_id") + ": " + e.getMessage());
        }
    }

    /**
     * The links worth trying to download from one comment (a "t1" object's data), in order:
     * images and GIFs posted in the comment itself (media_metadata), then the comment's hyperlinks (anchors in body_html),
     * then bare URLs in its text. Only http(s) links; duplicates (including the same i.redd.it/preview.redd.it file with
     * different size parameters) are returned once.
     */
    /**
     * preview.redd.it serves resized, recompressed copies (?width=640&amp;auto=webp...); the uploaded file itself is at
     * i.redd.it under the same id. Handles both "abc123.png" and the newer "some-title-v0-abc123.png" names.
     */
    private static final Pattern REDDIT_PREVIEW = Pattern.compile(
            "^https?://preview\\.redd\\.it/(?:[^/?#]*-v0-)?([a-zA-Z0-9]+)\\.(jpe?g|png|gif|webp)(?:[?#].*)?$",
            Pattern.CASE_INSENSITIVE);

    /** The original, full-resolution i.redd.it address for a preview.redd.it image link; other links are returned unchanged. */
    public static String toOriginalImageURL(String url) {
        Matcher m = REDDIT_PREVIEW.matcher(url);
        if (m.matches()) {
            return "https://i.redd.it/" + m.group(1) + "." + m.group(2).toLowerCase();
        }
        return url;
    }

    /**
     * The original file of an image or GIF uploaded to Reddit (a media_metadata entry: id plus mime type "m"),
     * or null when it is not a Reddit upload (e.g. a "giphy|..." embed) or the type is unknown.
     */
    static String getOriginalMediaURL(String id, JSONObject item) {
        if (id == null || !id.matches("[a-zA-Z0-9]+")) {
            return null;
        }
        String e = item.optString("e", "Image");
        if (!e.equals("Image") && !e.equals("AnimatedImage")) {
            return null;
        }
        String mime = item.optString("m", "").toLowerCase();
        String ext;
        switch (mime) {
            case "image/jpg":
            case "image/jpeg": ext = "jpg"; break;
            case "image/png":  ext = "png"; break;
            case "image/gif":  ext = "gif"; break;
            case "image/webp": ext = "webp"; break;
            default: return null;
        }
        return "https://i.redd.it/" + id + "." + ext;
    }

    public static List<String> getCommentLinks(JSONObject comment) {
        Set<String> keys = new HashSet<>();
        Set<String> links = new LinkedHashSet<>();

        JSONObject media = comment.optJSONObject("media_metadata");
        if (media != null) {
            for (String key : media.keySet()) {
                JSONObject item = media.optJSONObject(key);
                if (item == null || !"valid".equals(item.optString("status", "valid"))) {
                    continue;
                }
                String u = getOriginalMediaURL(key, item);
                if (u == null) {
                    JSONObject s = item.optJSONObject("s");
                    if (s == null) {
                        continue;
                    }
                    u = s.optString("gif", "");
                    if (u.isEmpty()) u = s.optString("mp4", "");
                    if (u.isEmpty()) u = s.optString("u", "");
                }
                addCommentLink(u, keys, links);
            }
        }

        String html = comment.optString("body_html", "");
        if (!html.isEmpty()) {
            // Reddit's JSON escapes the HTML once (&lt;a href=...&gt;) unless raw_json=1 was asked for.
            String decoded = html.contains("&lt;") ? Parser.unescapeEntities(html, false) : html;
            for (Element a : Jsoup.parse(decoded).select("a[href]")) {
                addCommentLink(a.attr("href"), keys, links);
            }
        }

        String body = Parser.unescapeEntities(comment.optString("body", ""), false).replace("\\_", "_");
        Matcher m = COMMENT_URL.matcher(body);
        while (m.find()) {
            addCommentLink(m.group(), keys, links);
        }
        return new ArrayList<>(links);
    }

    private static void addCommentLink(String link, Set<String> keys, Set<String> links) {
        String u = link.trim().replace("&amp;", "&");
        while (!u.isEmpty() && ".,;:!?'*".indexOf(u.charAt(u.length() - 1)) >= 0) {
            u = u.substring(0, u.length() - 1);
        }
        if (!u.startsWith("http://") && !u.startsWith("https://")) {
            return;
        }
        u = toOriginalImageURL(u);
        String key = u;
        try {
            URI uri = new URI(u);
            String host = uri.getHost() == null ? "" : uri.getHost().toLowerCase();
            if (host.endsWith("redd.it") && uri.getPath() != null && uri.getPath().length() > 1) {
                key = "redd.it" + uri.getPath(); // i.redd.it/x.png == preview.redd.it/x.png?width=640
            }
        } catch (URISyntaxException e) {
            return;
        }
        if (keys.add(key)) {
            links.add(u);
        }
    }

    private void handleBody(String body, String id, String title) {
        Pattern p = RipUtils.getURLRegex();
        Matcher m = p.matcher(body);
        while (m.find()) {
            String url = m.group(1);
            while (url.endsWith(")")) {
                url = url.substring(0, url.length() - 1);
            }
            handleURL(url, id, title);
        }
    }

    private void saveText(JSONArray jsonArray) throws JSONException {
        Path saveFileAs;

        JSONObject selfPost = jsonArray.getJSONObject(0).getJSONObject("data")
                .getJSONArray("children").getJSONObject(0).getJSONObject("data");
        JSONArray comments = jsonArray.getJSONObject(1).getJSONObject("data")
                .getJSONArray("children");

        if (selfPost.getString("selftext").equals("")) { return; }

        final String title = selfPost.getString("title");
        final String id = selfPost.getString("id");
        final String author = selfPost.getString("author");
        final String creationDate = new Date((long) selfPost.getInt("created") * 1000).toString();
        final String subreddit = selfPost.getString("subreddit");
        final String selfText = selfPost.getString("selftext_html");
        final String permalink = selfPost.getString("url");

        String html = TagCreator.html(
                head(
                        title(title),
                        style(rawHtml(HTML_STYLING))
                ),
                body(
                        div(
                                h1(title),
                                a(subreddit).withHref("https://www.reddit.com/r/" + subreddit),
                                a("Original").withHref(permalink),
                                br()
                        ).withClass("thing"),
                        div(
                                div(
                                        span(
                                                a(author).withHref("https://www.reddit.com/u/" + author)
                                        ).withClass("author op")
                                ).withClass("thing oppost")
                                        .withText(creationDate)
                                        .with(rawHtml(Jsoup.parse(selfText).text()))
                        ).withClass("flex")
                ).with(getComments(comments, author)),
                script(rawHtml(HTML_SCRIPT))
        ).renderFormatted();

        try {
            saveFileAs = Utils.getPath(workingDir
                    + "/"
                    + id + "_" + Utils.filesystemSafe(title)
                    + ".html");
            OutputStream out = Files.newOutputStream(saveFileAs);
            out.write(html.getBytes());
            out.close();
        } catch (IOException e) {
            logger.error("[!] Error creating save file path for description '" + url + "':", e);
            return;
        }

        logger.debug("Downloading " + url + "'s self post to " + saveFileAs);
        super.retrievingSource(permalink);
        if (!Files.exists(saveFileAs.getParent())) {
            logger.info("[+] Creating directory: " + Utils.removeCWD(saveFileAs.getParent()));
            try {
                Files.createDirectory(saveFileAs.getParent());
            } catch (IOException e) {
                e.printStackTrace();
            }
        }
    }

    private ContainerTag<DivTag> getComments(JSONArray comments, String author) {
        ContainerTag<DivTag> commentsDiv = div().withId("comments");

        for (int i = 0; i < comments.length(); i++) {
            JSONObject data = comments.getJSONObject(i).getJSONObject("data");

            try {
                ContainerTag<DivTag>  commentDiv =
                    div(
                            span(data.getString("author")).withClasses("author", iff(data.getString("author").equals(author), "op")),
                            a(new Date((long) data.getInt("created") * 1000).toString()).withHref("#" + data.getString("name"))
                    ).withClass("thing comment").withId(data.getString("name"))
                            .with(rawHtml(Jsoup.parse(data.getString("body_html")).text()));
                getNestedComments(data, commentDiv, author);
                commentsDiv.with(commentDiv);
            } catch (Exception e) {
                logger.debug("at index " + i + ", for this data: "  + data.toString() + e);
            }
        }
        return commentsDiv;
    }

    private ContainerTag<DivTag> getNestedComments(JSONObject data, ContainerTag<DivTag> parentDiv, String author) {
        if (data.has("replies") && data.get("replies") instanceof JSONObject) {
            JSONArray commentChildren = data.getJSONObject("replies").getJSONObject("data").getJSONArray("children");
            for (int i = 0; i < commentChildren.length(); i++) {
                JSONObject nestedComment = commentChildren
                        .getJSONObject(i).getJSONObject("data");

                String nestedCommentAuthor = nestedComment.optString("author");
                if (!nestedCommentAuthor.isBlank()) {
                    ContainerTag<DivTag> childDiv =
                            div(
                                    div(
                                            span(nestedCommentAuthor).withClasses("author", iff(nestedCommentAuthor.equals(author), "op")),
                                            a(new Date((long) nestedComment.getInt("created") * 1000).toString()).withHref("#" + nestedComment.getString("name"))
                                    ).withClass("comment").withId(nestedComment.getString("name"))
                                            .with(rawHtml(Jsoup.parse(nestedComment.getString("body_html")).text()))
                            ).withClass("child");

                    parentDiv.with(getNestedComments(nestedComment, childDiv, author));
                }
            }
        }
        return parentDiv;
    }

    /** The resolved download URLs for a v.redd.it video's separate DASH tracks. audioURL is null if the video has no audio track. */
    private static class RedditVideoManifest {
        final URL videoURL;
        final URL audioURL;

        RedditVideoManifest(URL videoURL, URL audioURL) {
            this.videoURL = videoURL;
            this.audioURL = audioURL;
        }
    }

    private RedditVideoManifest parseRedditVideoMPD(String vidURL) {
        try {
            org.jsoup.nodes.Document doc = Http.url(vidURL + "/DASHPlaylist.mpd").ignoreContentType().get();

            // v.redd.it serves video and audio as separate DASH tracks; pick the best-quality
            // Representation of each (highest height for video, highest bandwidth for audio).
            String videoBaseURL = selectBestRepresentation(doc, "video", "height");
            String audioBaseURL = selectBestRepresentation(doc, "audio", "bandwidth");
            if (videoBaseURL == null) {
                return null;
            }

            URL videoURL = new URI(vidURL + "/" + videoBaseURL).toURL();
            URL audioURL = audioBaseURL == null ? null : new URI(vidURL + "/" + audioBaseURL).toURL();
            return new RedditVideoManifest(videoURL, audioURL);
        } catch (IOException | URISyntaxException e) {
            logger.error("[!] Failed to parse DASH manifest for " + vidURL, e);
        }
        return null;
    }

    /**
     * Finds the BaseURL of the Representation with the largest value of rankAttr
     * (e.g. "height" for video, "bandwidth" for audio) within the AdaptationSet
     * of the given contentType ("video" or "audio"). Returns null if there's no
     * matching AdaptationSet (e.g. most videos have no separate audio track).
     */
    private String selectBestRepresentation(org.jsoup.nodes.Document doc, String contentType, String rankAttr) {
        int best = -1;
        String baseURL = null;
        for (org.jsoup.nodes.Element rep : doc.select(
                "MPD > Period > AdaptationSet[contenttype=" + contentType + "] > Representation")) {
            int value;
            try {
                value = Integer.parseInt(rep.attr(rankAttr));
            } catch (NumberFormatException e) {
                value = 0;
            }
            String candidate = rep.select("BaseURL").text();
            if (!candidate.isEmpty() && value > best) {
                best = value;
                baseURL = candidate;
            }
        }
        return baseURL;
    }

    /**
     * Downloads a v.redd.it video's video and (if present) audio tracks and muxes them into
     * a single playable file at savePath. Runs synchronously since it needs to combine two
     * separate downloads before the file exists, unlike the addURLToDownload()/thread-pool
     * path used for every other download.
     */
    private void downloadRedditVideo(RedditVideoManifest manifest, Path savePath) {
        RipUrlId ripUrlId = new RipUrlId(getClass(), getHost(), manifest.videoURL);
        // Mirrors addURLToDownload()'s own "only download one file if this is a test" gate,
        // since this path doesn't go through addURLToDownload at all.
        if (isThisATest() && (itemsCompleted.size() > 0 || itemsErrored.size() > 0)) {
            return;
        }

        Path videoTemp = null;
        Path audioTemp = null;
        try {
            Files.createDirectories(savePath.getParent());
            videoTemp = Files.createTempFile("ripme-reddit-video-", ".mp4");
            downloadToFile(manifest.videoURL, videoTemp);

            if (manifest.audioURL != null) {
                audioTemp = Files.createTempFile("ripme-reddit-audio-", ".mp4");
                try {
                    downloadToFile(manifest.audioURL, audioTemp);
                    muxVideoAudio(videoTemp, audioTemp, savePath);
                } catch (Exception e) {
                    // Muxing is best-effort (e.g. an unusual DASH segment layout mp4parser
                    // doesn't handle): fall back to the silent video rather than losing the
                    // download entirely, matching this ripper's pre-audio-muxing behavior.
                    logger.warn("[!] Failed to mux audio into " + savePath + ", saving video without audio", e);
                    Files.copy(videoTemp, savePath, StandardCopyOption.REPLACE_EXISTING);
                }
            } else {
                Files.copy(videoTemp, savePath, StandardCopyOption.REPLACE_EXISTING);
            }
            downloadCompleted(ripUrlId, savePath);
        } catch (IOException e) {
            logger.error("[!] Failed to download reddit video to " + savePath, e);
            downloadErrored(ripUrlId, e.getMessage());
        } finally {
            deleteQuietly(videoTemp);
            deleteQuietly(audioTemp);
        }
    }

    private void downloadToFile(URL url, Path dest) throws IOException {
        // Uses a raw HttpURLConnection, like DownloadFileThread, rather than Http.java's
        // jsoup-based wrapper: jsoup's Connection.Response doesn't reliably keep the
        // underlying connection open for streaming a large body via bodyStream().
        int timeout = Utils.getConfigInteger("download.timeout", 60000);
        HttpURLConnection conn = (HttpURLConnection) url.openConnection();
        conn.setRequestProperty("User-agent", USER_AGENT);
        conn.setConnectTimeout(timeout);
        conn.setReadTimeout(timeout);
        try (InputStream is = new BufferedInputStream(conn.getInputStream())) {
            Files.copy(is, dest, StandardCopyOption.REPLACE_EXISTING);
        } finally {
            conn.disconnect();
        }
    }

    private void muxVideoAudio(Path video, Path audio, Path output) throws IOException {
        Movie videoMovie = MovieCreator.build(video.toAbsolutePath().toString());
        Movie audioMovie = MovieCreator.build(audio.toAbsolutePath().toString());
        Movie result = new Movie();
        for (Track t : videoMovie.getTracks()) {
            result.addTrack(t);
        }
        for (Track t : audioMovie.getTracks()) {
            result.addTrack(t);
        }
        Container out = new DefaultMp4Builder().build(result);
        try (FileChannel fc = FileChannel.open(output, StandardOpenOption.CREATE, StandardOpenOption.WRITE,
                StandardOpenOption.TRUNCATE_EXISTING)) {
            out.writeContainer(fc);
        }
    }

    private void deleteQuietly(Path p) {
        if (p != null) {
            try {
                Files.deleteIfExists(p);
            } catch (IOException e) {
                logger.debug("Failed to delete temp file " + p, e);
            }
        }
    }

    private void handleURL(String theUrl, String id, String title) {
        theUrl = toOriginalImageURL(theUrl);
        URL originalURL;
        try {
            originalURL = new URI(theUrl).toURL();
        } catch (MalformedURLException | URISyntaxException e) {
            return;
        }
        String subdirectory = "";
        if (Utils.getConfigBoolean("reddit.use_sub_dirs", true)) {
            if (Utils.getConfigBoolean("album_titles.save", true)) {
                subdirectory = title;
                title = "-" + title + "-";
            } else {
                title = "";
            }
        }

        List<URL> urls = RipUtils.getFilesFromURL(originalURL);
        if (urls.size() == 1) {
            String url = urls.get(0).toExternalForm();
            Pattern p = Pattern.compile("https?://i.reddituploads.com/([a-zA-Z0-9]+)\\?.*");
            Matcher m = p.matcher(url);
            if (m.matches()) {
                // It's from reddituploads. Assume .jpg extension.
                String savePath = this.workingDir + "/";
                savePath += id + "-" + m.group(1) + Utils.filesystemSafe(title) + ".jpg";
                addURLToDownload(urls.get(0), Utils.getPath(savePath));
            } else if (url.contains("v.redd.it")) {
                // v.redd.it rate limits us if we request DASH manifests/videos too fast,
                // same as redgifs.com below, and v.redd.it links are common in subreddit
                // listings with many video posts fetched back-to-back.
                sleep(3000);
                String savePath = this.workingDir + "/";
                savePath += id + "-" + url.split("/")[3] + Utils.filesystemSafe(title) + ".mp4";
                RedditVideoManifest manifest = parseRedditVideoMPD(urls.get(0).toExternalForm());
                if (manifest != null) {
                    logger.info("url: " + manifest.videoURL + " audio: " + manifest.audioURL + " file: " + savePath);
                    downloadRedditVideo(manifest, Utils.getPath(savePath));
                } else {
                    logger.warn("[!] Skipping video, could not resolve download URL from DASH manifest: " + url);
                }
            } else {
                if (url.contains("redgifs.com")) {
                    // redgifs.com rate limits us if we download too fast,
                    // and redgifs.com is a pretty common link on Reddit.
                    sleep(3000);
                }
                addURLToDownload(urls.get(0), Utils.filesystemSafe(id + title), "", theUrl, null);
            }
        } else if (urls.size() > 1) {
            for (int i = 0; i < urls.size(); i++) {
                String prefix = id + "";
                if (Utils.getConfigBoolean("download.save_order", true)) {
                    prefix += String.format("%03d-", i + 1);
                }
                addURLToDownload(urls.get(i), prefix, subdirectory, theUrl, null);
            }
        }
    }

    private void handleGallery(JSONArray data, JSONObject metadata, String id, String title){
        //TODO handle captions and caption urls
        String subdirectory = "";
        if (Utils.getConfigBoolean("reddit.use_sub_dirs", true)) {
            if (Utils.getConfigBoolean("album_titles.save", true)) {
                subdirectory = title;
            }
        }
        for (int i = 0; i < data.length(); i++) {
            String mediaId = data.getJSONObject(i).getString("media_id");
            JSONObject media = metadata.getJSONObject(mediaId);
            String prefix = id + "-";
            if (Utils.getConfigBoolean("download.save_order", true)) {
                //announcement says up to 20 (https://www.reddit.com/r/announcements/comments/hrrh23/now_you_can_make_posts_with_multiple_images/)
                prefix += String.format("%02d-", i + 1);
            }
            try {
                URL mediaURL;
                String original = getOriginalMediaURL(mediaId, media);
                if (original != null) {
                    mediaURL = new URI(original).toURL(); // full resolution, not the preview.redd.it copy
                } else if (!media.getJSONObject("s").isNull("gif")) {
            		mediaURL = new URI(media.getJSONObject("s").getString("gif").replaceAll("&amp;", "&")).toURL();
            	} else {
            		mediaURL = new URI(toOriginalImageURL(media.getJSONObject("s").getString("u").replaceAll("&amp;", "&"))).toURL();
            	}
                addURLToDownload(mediaURL, prefix, subdirectory);
            } catch (MalformedURLException | JSONException | URISyntaxException e) {
                logger.error("[!] Unable to parse gallery JSON:\ngallery_data:\n" + data +"\nmedia_metadata:\n" + metadata);
            }
        }
    }

    @Override
    public String getHost() {
        return HOST;
    }

    @Override
    public String getGID(URL url) throws MalformedURLException {
        // User
        Pattern p = Pattern.compile("^https?://[a-zA-Z0-9.]{0,4}reddit\\.com/(user|u)/([a-zA-Z0-9_\\-]{3,}).*$");
        Matcher m = p.matcher(url.toExternalForm());
        if (m.matches()) {
            return "user_" + m.group(m.groupCount());
        }

        // Post
        p = Pattern.compile("^https?://[a-zA-Z0-9.]{0,4}reddit\\.com/.*comments/([a-zA-Z0-9]{1,8}).*$");
        m = p.matcher(url.toExternalForm());
        if (m.matches()) {
            return "post_" + m.group(m.groupCount());
        }

        // Gallery
        p = Pattern.compile("^https?://[a-zA-Z0-9.]{0,4}reddit\\.com/gallery/([a-zA-Z0-9]+).*$");
        m = p.matcher(url.toExternalForm());
        if (m.matches()) {
            return "post_" + m.group(m.groupCount());
        }

        // Subreddit
        p = Pattern.compile("^https?://[a-zA-Z0-9.]{0,4}reddit\\.com/r/([a-zA-Z0-9_]+).*$");
        m = p.matcher(url.toExternalForm());
        if (m.matches()) {
            return "sub_" + m.group(m.groupCount());
        }

        throw new MalformedURLException("Only accepts user pages, subreddits, post, or gallery can't understand " + url);
    }

    private static final String HTML_STYLING = " .author { font-weight: bold; } .op { color: blue; } .comment { border: 0px; margin: 0 0 25px; padding-left: 5px; } .child { margin: 2px 0 0 20px; border-left: 2px dashed #AAF; } .collapsed { background: darkgrey; margin-bottom: 0; } .collapsed > div { display: none; } .md { max-width: 840px; padding-right: 1em; } h1 { margin: 0; } body { position: relative; background-color: #eeeeec; color: #00000a; font-weight: 400; font-style: normal; font-variant: normal; font-family: Helvetica,Arial,sans-serif; line-height: 1.4 } blockquote { margin: 5px 5px 5px 15px; padding: 1px 1px 1px 15px; max-width: 60em; border: 1px solid #ccc; border-width: 0 0 0 1px; } pre { white-space: pre-wrap; } img, video { max-width: 60vw; max-height: 90vh; object-fit: contain; } .thing { overflow: hidden; margin: 0 5px 3px 40px; border: 1px solid #e0e0e0; background-color: #fcfcfb; } :target > .md { border: 5px solid blue; } .post { margin-bottom: 20px; margin-top: 20px; } .gold { background: goldenrod; } .silver { background: silver; } .platinum { background: aqua; } .deleted { background: #faa; } .md.deleted { background: inherit; border: 5px solid #faa; } .oppost { background-color: #EEF; } blockquote > p { margin: 0; } #related { max-height: 20em; overflow-y: scroll; background-color: #F4FFF4; } #related h3 { position: sticky; top: 0; background-color: white; } .flex { display: flex; flex-flow: wrap; flex-direction: row-reverse; justify-content: flex-end; } ";
    private static final String HTML_SCRIPT = "document.addEventListener('mousedown', function(e) { var t = e.target; if (t.className == 'author') { t = t.parentElement; } if (t.classList.contains('comment')) { t.classList.toggle('collapsed'); e.preventDefault(); e.stopPropagation(); return false; } });";

}
