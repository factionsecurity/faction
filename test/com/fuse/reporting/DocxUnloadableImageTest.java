package com.fuse.reporting;

import static org.junit.Assert.assertEquals;
import static org.junit.Assert.assertFalse;
import static org.junit.Assert.assertNotNull;
import static org.junit.Assert.assertTrue;

import java.util.ArrayList;
import java.util.List;

import javax.persistence.EntityManager;
import javax.persistence.EntityManagerFactory;
import javax.persistence.Query;

import org.docx4j.XmlUtils;
import org.docx4j.openpackaging.packages.WordprocessingMLPackage;
import org.junit.Test;
import org.mockito.Mockito;

import com.fuse.dao.AppStore;
import com.fuse.dao.Assessment;
import com.fuse.dao.AssessmentType;
import com.fuse.dao.CustomField;
import com.fuse.dao.RiskLevel;
import com.fuse.dao.Teams;
import com.fuse.dao.Vulnerability;

/**
 * An img whose src is empty or relative made the XHTML importer fail with
 * a NullPointerException in Docx4jReplacedElementFactory, and one such
 * image lost the whole report. Such a tag is not a picture (usually it is
 * an example payload quoted in a finding), so it is now written into the
 * report as text.
 */
public class DocxUnloadableImageTest {

	private static final String PNG = "data:image/png;base64,"
			+ "iVBORw0KGgoAAAANSUhEUgAAAAEAAAABCAYAAAAfFcSJAAAADUlEQVR42mNkYPhfDwAChwGA60e6kgAAAABJRU5ErkJggg==";

	// every one of these failed the report with a NullPointerException
	private static final String[] UNLOADABLE = { "", "a", "foo.png", "/faction/img/x.png", "getImage?id=abc",
			"getImage?id=12", "//host/x.png", "x y.png", "../portal/getImage?id=1:abc" };

	@Test
	public void reportSurvivesAnImageThatCannotBeLoaded() throws Exception {
		for (String src : UNLOADABLE) {
			String docXml = generate(buildAssessment(
					"<p>Before</p><p>Text <img src=\"" + src + "\" /></p><p>After</p>"));
			assertTrue("text lost for src [" + src + "]",
					docXml.contains("Before") && docXml.contains("Text") && docXml.contains("After"));
		}
	}

	// an example XSS payload typed into a description is stored as a real
	// img tag with a src that leads nowhere; the report must show it
	@Test
	public void anExamplePayloadIsShownAsTextInTheReport() throws Exception {
		String text = reportText(generate(buildAssessment(
				"<p>The payload xss<img src=\"a\" />test was reflected in the response.</p>")));
		assertTrue(text, text.contains("The payload xss<img src=\"a\" />test was reflected in the response."));
	}

	@Test
	public void anExamplePayloadIsShownAsTextWhenPrecompiled() throws Exception {
		Assessment assessment = buildAssessment(
				"<p>The payload xss<img src=\"a\" />test was reflected in the response.</p>");
		Vulnerability v = assessment.getVulns().get(0);
		new DocxPrecompiler("Calibri", "p { margin: 0; }").compile(v);
		assertNotNull(v.getCachedDescXml());
		String text = reportText(generate(assessment));
		assertTrue(text, text.contains("The payload xss<img src=\"a\" />test was reflected in the response."));
	}

	@Test
	public void reportSurvivesAnImageWithNoSrc() throws Exception {
		String docXml = generate(buildAssessment("<p>Before</p><p>Text <img alt=\"x\" /></p><p>After</p>"));
		assertTrue(docXml.contains("Before") && docXml.contains("After"));
	}

	@Test
	public void precompilerSurvivesAnImageThatCannotBeLoaded() throws Exception {
		for (String src : UNLOADABLE) {
			Assessment assessment = buildAssessment(
					"<p>Before</p><p>Text <img src=\"" + src + "\" /></p><p>After</p>");
			Vulnerability v = assessment.getVulns().get(0);
			new DocxPrecompiler("Calibri", "p { margin: 0; }").compile(v);
			assertNotNull("precompile failed for src [" + src + "]", v.getCachedDescXml());
			assertTrue(v.getCachedDescXml().contains("After"));
		}
	}

	@Test
	public void aLoadableImageIsStillInTheReport() throws Exception {
		String docXml = generate(buildAssessment(
				"<p>Before</p><p><img src=\"" + PNG + "\" /></p><p><img src=\"\" /></p><p>After</p>"));
		assertTrue("the inline image is missing", docXml.contains("<w:drawing"));
		assertTrue(docXml.contains("After"));
	}

	@Test
	public void onlyUnloadableImagesBecomeText() {
		String data = "<img src=\"" + PNG + "\"></img>";
		String http = "<img alt='a' src='https://example.com/a.png?x=1&amp;y=2' />";
		assertEquals("<p>a" + data + "b" + http + "c</p>", DocxUtils.showUnloadableImagesAsText(
				"<p>a" + data + "b" + http + "c</p>"));
		assertEquals("<p>a&lt;img src=\"a\" /&gt;b</p>",
				DocxUtils.showUnloadableImagesAsText("<p>a<img src=\"a\" />b</p>"));
		// the closing tag added while centering is not part of what was written
		assertEquals("<p>a&lt;img src=\"\"&gt;b</p>",
				DocxUtils.showUnloadableImagesAsText("<p>a<img src=\"\"></img>b</p>"));
		assertEquals("<p>a&lt;IMG SRC='getImage?id=12'&gt;b</p>",
				DocxUtils.showUnloadableImagesAsText("<p>a<IMG SRC='getImage?id=12'>b</p>"));
		assertEquals("<p>a&lt;img alt=\"x\"&gt;b</p>",
				DocxUtils.showUnloadableImagesAsText("<p>a<img alt=\"x\">b</p>"));
		// entities already in the tag are kept, a bare ampersand is escaped
		assertEquals("<p>&lt;img src=\"x?a=1&amp;b=2&c\" /&gt;</p>".replace("&c", "&amp;c"),
				DocxUtils.showUnloadableImagesAsText("<p><img src=\"x?a=1&amp;b=2&c\" /></p>"));
		assertFalse(DocxUtils.showUnloadableImagesAsText("<p><img src=\"http://bad host/a.png\" /></p>")
				.contains("<img"));
		assertFalse(DocxUtils.showUnloadableImagesAsText("<p><img src=\"data:\" /></p>").contains("<img"));
		assertTrue(DocxUtils.showUnloadableImagesAsText("<p>x</p><img src=\"\" />" + data).endsWith(data));
		assertEquals("<p>no images</p>", DocxUtils.showUnloadableImagesAsText("<p>no images</p>"));
	}

	// the report's visible text, paragraph by paragraph
	private static String reportText(String docXml) {
		StringBuilder sb = new StringBuilder();
		java.util.regex.Matcher m = java.util.regex.Pattern.compile("<w:t(?: [^>]*)?>([^<]*)</w:t>|</w:p>")
				.matcher(docXml);
		while (m.find()) {
			sb.append(m.group(1) == null ? "\n" : m.group(1));
		}
		return sb.toString().replace("&lt;", "<").replace("&gt;", ">").replace("&quot;", "\"").replace("&amp;", "&");
	}

	// ============================================================
	// Fixture
	// ============================================================

	private static Assessment buildAssessment(String description) {
		Teams team = new Teams();
		team.setId(123l);
		team.setTeamName("Hacking Team");
		AssessmentType type = new AssessmentType();
		type.setId(1235l);
		type.setType("Assessment Type");

		List<RiskLevel> levels = new ArrayList<>();
		String[] risk = { "Informational", "Recommended", "Low", "Medium", "High", "Critical" };
		for (int i = 0; i < 10; i++) {
			RiskLevel level = new RiskLevel();
			level.setRiskId(i);
			if (i < risk.length)
				level.setRisk(risk[i]);
			levels.add(level);
		}

		Assessment assessment = GenerateReport.createTestAssessment(team, type, levels, new String[] { "S1" });
		assessment.setGuid("test-guid");
		assessment.getVulns().clear();

		Vulnerability v = new Vulnerability();
		v.setLevels(levels);
		v.setId(1l);
		v.setName("Issue 1");
		v.setImpact(3l);
		v.setLikelyhood(3l);
		v.setOverall(3l);
		v.setTracking("VID-1");
		v.setAssessmentId(1l);
		v.setCustomFields(new ArrayList<CustomField>());
		v.setDescription(description);
		v.setRecommendation("Rec1");
		assessment.getVulns().add(v);
		return assessment;
	}

	private static String generate(Assessment assessment) throws Exception {
		WordprocessingMLPackage mlp = WordprocessingMLPackage.createPackage();
		mlp.getMainDocumentPart().addParagraphOfText("${fiBegin}");
		mlp.getMainDocumentPart().addParagraphOfText("${vulnName}");
		mlp.getMainDocumentPart().addParagraphOfText("${desc}");
		mlp.getMainDocumentPart().addParagraphOfText("${rec}");
		mlp.getMainDocumentPart().addParagraphOfText("${fiEnd}");
		mlp.getMainDocumentPart().addParagraphOfText("End of report");

		EntityManagerFactory emf = Mockito.mock(EntityManagerFactory.class);
		EntityManager em = Mockito.mock(EntityManager.class);
		Query query = Mockito.mock(Query.class);
		Mockito.when(emf.createEntityManager()).thenReturn(em);
		Mockito.when(em.createQuery("from AppStore order by order")).thenReturn(query);
		Mockito.when(query.getResultList()).thenReturn(new ArrayList<AppStore>());

		DocxUtils genDoc = new DocxUtils(emf, mlp, assessment);
		genDoc.FONT = "Calibri";
		mlp = genDoc.generateDocx("p { margin: 0; }");
		return XmlUtils.marshaltoString(mlp.getMainDocumentPart().getContents(), true, true);
	}
}
