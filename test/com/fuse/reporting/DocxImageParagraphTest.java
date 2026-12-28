package com.fuse.reporting;

import static org.junit.Assert.assertEquals;
import static org.junit.Assert.assertNotNull;
import static org.junit.Assert.assertTrue;
import static org.junit.Assert.fail;

import java.io.StringReader;
import java.util.ArrayList;
import java.util.List;

import javax.persistence.EntityManager;
import javax.persistence.EntityManagerFactory;
import javax.persistence.Query;
import javax.xml.parsers.DocumentBuilderFactory;

import org.docx4j.XmlUtils;
import org.docx4j.openpackaging.packages.WordprocessingMLPackage;
import org.junit.Test;
import org.mockito.Mockito;
import org.xml.sax.InputSource;
import org.xml.sax.SAXException;

import com.fuse.dao.AppStore;
import com.fuse.dao.Assessment;
import com.fuse.dao.AssessmentType;
import com.fuse.dao.CustomField;
import com.fuse.dao.RiskLevel;
import com.fuse.dao.Teams;
import com.fuse.dao.Vulnerability;

/**
 * A paragraph that holds an image is rewritten to a centered block. The
 * opening and closing tags were rewritten independently, so a paragraph
 * that matched only one of the two patterns (text before the image, a
 * caption after it, a styled paragraph) came out with mismatched tags and
 * the XHTML importer rejected the whole field:
 * "The element type "p" must be terminated by the matching end-tag".
 */
public class DocxImageParagraphTest {

	// a 1x1 PNG, inline so no database is needed to resolve it
	private static final String IMG = "<img src=\"data:image/png;base64,"
			+ "iVBORw0KGgoAAAANSUhEUgAAAAEAAAABCAYAAAAfFcSJAAAADUlEQVR42mNkYPhfDwAChwGA60e6kgAAAABJRU5ErkJggg==\" />";
	// the image rewrite only runs on fields that mention getImage
	private static final String TRIGGER = "<p>getImage</p>";

	// only the closing pattern used to match: <p> ... </center>
	private static final String TEXT_BEFORE_IMAGE = TRIGGER + "<p>Before</p><p>Screenshot: " + IMG
			+ "<br /></p><p>After</p>";
	private static final String STYLED_PARAGRAPH = TRIGGER + "<p>Before</p><p style=\"text-align: center\">" + IMG
			+ "<br /></p><p>After</p>";
	// only the opening pattern used to match: <center> ... </p>
	private static final String CAPTION_AFTER_IMAGE = TRIGGER + "<p>Before</p><p>" + IMG + "Figure 1</p><p>After</p>";
	private static final String NO_TRAILING_BREAK = TRIGGER + "<p>Before</p><p>" + IMG + "</p><p>After</p>";
	// both match: the case that always worked
	private static final String IMAGE_ALONE = TRIGGER + "<p>Before</p><p>" + IMG + "<br /></p><p>After</p>";

	private static final String[] ALL = { TEXT_BEFORE_IMAGE, STYLED_PARAGRAPH, CAPTION_AFTER_IMAGE,
			NO_TRAILING_BREAK, IMAGE_ALONE };

	@Test
	public void precompilerAcceptsEveryImageParagraph() throws Exception {
		for (String html : ALL) {
			Assessment assessment = buildAssessment(html);
			Vulnerability v = assessment.getVulns().get(0);
			new DocxPrecompiler("Calibri", "p { margin: 0; }").compile(v);
			assertNotNull("precompile failed for: " + html, v.getCachedDescXml());
			assertTrue("text lost for: " + html, v.getCachedDescXml().contains("After"));
		}
	}

	@Test
	public void liveConversionAcceptsEveryImageParagraph() throws Exception {
		for (String html : ALL) {
			String docXml = generate(buildAssessment(html));
			assertTrue("text lost for: " + html, docXml.contains("Before") && docXml.contains("After"));
		}
	}

	@Test
	public void textBesideTheImageSurvives() throws Exception {
		Assessment assessment = buildAssessment(TEXT_BEFORE_IMAGE + CAPTION_AFTER_IMAGE);
		Vulnerability v = assessment.getVulns().get(0);
		new DocxPrecompiler("Calibri", "p { margin: 0; }").compile(v);
		assertNotNull(v.getCachedDescXml());
		assertTrue(v.getCachedDescXml().contains("Screenshot:"));
		assertTrue(v.getCachedDescXml().contains("Figure 1"));

		v.setCachedDescXml(null);
		v.setCachedDescHash(null);
		String docXml = generate(assessment);
		assertTrue("text before the image is missing", docXml.contains("Screenshot:"));
		assertTrue("caption after the image is missing", docXml.contains("Figure 1"));
	}

	@Test
	public void rewrittenMarkupIsAlwaysWellFormed() throws Exception {
		for (String html : ALL) {
			String out = DocxUtils.centerImageParagraphs(html);
			try {
				DocumentBuilderFactory.newInstance().newDocumentBuilder()
						.parse(new InputSource(new StringReader("<div>" + out + "</div>")));
			} catch (SAXException e) {
				fail(html + " became " + out + ": " + e.getMessage());
			}
		}
	}

	@Test
	public void onlyImageOnlyParagraphsAreCentered() {
		String img = IMG.replace(" />", "></img>");
		assertEquals(TRIGGER + "<p>Before</p><center>" + img + "</center><p>After</p>",
				DocxUtils.centerImageParagraphs(IMAGE_ALONE));
		assertEquals(TRIGGER + "<p>Before</p><center>" + img + "</center><p>After</p>",
				DocxUtils.centerImageParagraphs(NO_TRAILING_BREAK));
		assertEquals(TRIGGER + "<p>Before</p><p>Screenshot: " + img + "<br /></p><p>After</p>",
				DocxUtils.centerImageParagraphs(TEXT_BEFORE_IMAGE));
		assertEquals(TRIGGER + "<p>Before</p><p>" + img + "Figure 1</p><p>After</p>",
				DocxUtils.centerImageParagraphs(CAPTION_AFTER_IMAGE));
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
