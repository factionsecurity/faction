package com.fuse.utils;

import static org.junit.Assert.assertEquals;
import static org.junit.Assert.assertFalse;
import static org.junit.Assert.assertNotNull;
import static org.junit.Assert.assertTrue;

import java.util.ArrayList;

import org.junit.Test;

import com.fuse.dao.CustomField;
import com.fuse.dao.Vulnerability;
import com.fuse.reporting.DocxPrecompiler;

/**
 * An example payload quoted in a finding, such as
 * {@code <img src=a onerror=alert(1)>}, was saved as a real img tag: the
 * Markdown editor and the API both pass raw HTML through, and the allow-list
 * keeps img with a src because screenshots need it. The saved tag showed as
 * a broken image and the report converter could not load it, and the
 * allow-list had removed the handler, the part of the payload that mattered.
 * An img that is not a picture is now saved as text, exactly as it was
 * written.
 */
public class PayloadImageTagTest {

	private static final String PNG = "data:image/png;base64,"
			+ "iVBORw0KGgoAAAANSUhEUgAAAAEAAAABCAYAAAAfFcSJAAAADUlEQVR42mNkYPhfDwAChwGA60e6kgAAAABJRU5ErkJggg==";

	// what a reader sees once the stored HTML is rendered
	private static String visible(String html) {
		return html.replaceAll("<[^>]+>", "").replace("&lt;", "<").replace("&gt;", ">").replace("&#34;", "\"")
				.replace("&quot;", "\"").replace("&#61;", "=").replace("&#39;", "'").replace("&#43;", "+")
				.replace("&#96;", "`").replace("&#64;", "@").replace("&amp;", "&");
	}

	@Test
	public void aQuotedPayloadIsSavedAsText() {
		String saved = FSUtils.sanitizeHTML("<p>The payload xss<img src=a onerror=alert(1)>test was reflected.</p>");
		assertFalse("still a tag: " + saved, saved.toLowerCase().contains("<img"));
		// the whole payload, handler included, is what the reader sees
		assertEquals("The payload xss<img src=a onerror=alert(1)>test was reflected.", visible(saved));
	}

	@Test
	public void aPayloadKeepsItsQuotesAndHandler() {
		String saved = FSUtils.sanitizeHTML("<p>xss<img src=\"a\" onerror=alert(1)/>test</p>");
		assertFalse("still a tag: " + saved, saved.toLowerCase().contains("<img"));
		assertEquals("xss<img src=\"a\" onerror=alert(1)/>test", visible(saved));
	}

	// the editor marks every img it holds; that attribute was never typed
	@Test
	public void theEditorsOwnAttributeIsNotPartOfThePayload() {
		String saved = FSUtils.sanitizeHTML("<p>xss<img src=\"a\" contenteditable=\"false\">test</p>");
		assertFalse(saved.toLowerCase().contains("<img"));
		assertEquals("xss<img src=\"a\">test", visible(saved));
	}

	@Test
	public void theTagAsTheEditorSendsItIsSavedAsText() {
		String saved = FSUtils.sanitizeHTML("<p>The payload xss<img src=\"a\" />test was reflected.</p>");
		assertFalse(saved.toLowerCase().contains("<img"));
		assertEquals("The payload xss<img src=\"a\" />test was reflected.", visible(saved));
	}

	@Test
	public void sourcesThatAreNotPicturesBecomeText() {
		String[] notPictures = { "<img src=\"\">", "<img src=foo.png>", "<img src='/app/x.png'>",
				"<IMG SRC=\"//host/x.png\">", "<img src=\"data:text/html,x\">", "<img src=\"http://\">" };
		for (String tag : notPictures) {
			String saved = FSUtils.sanitizeHTML("<p>before " + tag + " after</p>");
			assertFalse(tag + " is still a tag: " + saved, saved.toLowerCase().contains("<img"));
			assertTrue(tag + " lost its text: " + saved, visible(saved).toLowerCase().startsWith("before <img src="));
			assertTrue(visible(saved).endsWith(" after"));
		}
	}

	// the allow-list used to remove these without a trace
	@Test
	public void tagsTheAllowListWouldRemoveAreKeptAsText() {
		String[] payloads = { "<img>", "<img alt=\"x\">", "<img src=\"javascript:alert(1)\">",
				"<img src=\"file:///etc/passwd\">", "<img/src=a/onerror=alert(1)>" };
		for (String tag : payloads) {
			String saved = FSUtils.sanitizeHTML("<p>before " + tag + " after</p>");
			assertFalse(tag + " is still a tag: " + saved, saved.toLowerCase().contains("<img"));
			assertEquals("before " + tag + " after", visible(saved));
		}
	}

	// a real picture is still an image, and still loses its handler
	@Test
	public void aPictureWithAHandlerLosesTheHandler() {
		String saved = FSUtils.sanitizeHTML("<p><img src=\"https://example.com/a.png\" onerror=alert(1)></p>");
		assertTrue(saved, saved.contains("<img src=\"https://example.com/a.png\""));
		assertFalse(saved, saved.contains("onerror"));
	}

	@Test
	public void realPicturesAreStillImages() {
		String[] pictures = { "getImage?id=12:abc-def-123", PNG, "https://example.com/a.png", "http://example.com/a.png" };
		for (String src : pictures) {
			String saved = FSUtils.sanitizeHTML("<p><img src=\"" + src + "\"><br></p>");
			assertTrue(src + " is no longer an image: " + saved, saved.contains("<img src=\""));
			assertFalse(saved.contains("&lt;img"));
		}
	}

	@Test
	public void aPictureBesideAPayloadIsKept() {
		String saved = FSUtils.sanitizeHTML("<p>xss<img src=a>test</p><p><img src=\"" + PNG + "\"></p>");
		assertTrue(saved, saved.contains("<img src=\"data:image/png;base64,iVBORw0KGgo"));
		assertTrue(saved, visible(saved).contains("xss<img src=a>test"));
	}

	@Test
	public void savingAgainChangesNothing() {
		String once = FSUtils.sanitizeHTML("<p>xss<img src=a onerror=alert(1)>test <img src=\"" + PNG + "\"></p>");
		assertEquals(once, FSUtils.sanitizeHTML(once));
	}

	// many unclosed tags must not make the scan slow
	@Test(timeout = 5000)
	public void manyUnclosedTagsAreScannedOnce() {
		StringBuilder hostile = new StringBuilder();
		for (int i = 0; i < 200000; i++) {
			hostile.append("<imgb <img ");
		}
		String out = FSUtils.imagesThatAreNotPicturesToText(hostile.toString());
		assertEquals(hostile.length(), out.length());
	}

	@Test
	public void otherTagsThatStartWithImgAreLeftAlone() {
		assertEquals("<image src=a><imgs src=a>", FSUtils.imagesThatAreNotPicturesToText("<image src=a><imgs src=a>"));
		assertEquals("&lt;IMG/src&#61;a&gt;", FSUtils.imagesThatAreNotPicturesToText("<IMG/src=a>"));
	}

	@Test
	public void nothingExecutableSurvives() {
		String saved = FSUtils.sanitizeHTML("<img src=x onerror=\"alert(1)\"><script>alert(2)</script>"
				+ "<img src=\"a\" title=\">\"><svg onload=alert(3)><img src='x' onerror='if(a>b)alert(4)'>");
		String lower = saved.toLowerCase();
		assertFalse(saved, lower.contains("<img") || lower.contains("<script") || lower.contains("<svg"));
		assertFalse(saved, saved.matches("(?s).*<[a-zA-Z][^>]*\\son\\w+\\s*=.*"));
	}

	@Test
	public void aPayloadSentAsMarkdownThroughTheApiIsSavedAsText() {
		String saved = FSUtils.sanitizeHTML(FSUtils.convertFromMarkDown("The payload xss<img src=a onerror=alert(1)>test was reflected."));
		assertFalse(saved.toLowerCase().contains("<img"));
		assertTrue(saved, visible(saved).contains("The payload xss<img src=a onerror=alert(1)>test was reflected."));
	}

	@Test
	public void aMarkdownImageThatIsNotAPictureIsSavedAsText() {
		String saved = FSUtils.sanitizeHTML(FSUtils.convertFromMarkDown("The payload xss![](a)test was reflected."));
		assertFalse(saved, saved.toLowerCase().contains("<img"));
		assertTrue(saved, visible(saved).contains("The payload xss<img src=\"a\""));
		assertTrue(saved, visible(saved).contains("test was reflected."));
	}

	@Test
	public void aFindingSavedWithAPayloadConvertsForTheReport() {
		Vulnerability v = new Vulnerability();
		v.setId(1l);
		v.setName("Issue 1");
		v.setCustomFields(new ArrayList<CustomField>());
		v.setDescription("<p>The payload xss<img src=\"a\" />test was reflected.</p>");
		v.setRecommendation("Rec");
		assertFalse(v.getDescription().toLowerCase().contains("<img"));

		new DocxPrecompiler("Calibri", "p { margin: 0; }").compile(v);
		assertNotNull("the finding could not be converted for the report", v.getCachedDescXml());
		String text = v.getCachedDescXml().replaceAll("<[^>]+>", "").replace("&lt;", "<").replace("&gt;", ">")
				.replace("&quot;", "\"");
		assertTrue(text, text.contains("The payload xss<img src=\"a\" />test was reflected."));
	}
}
