package org.fuse.docx;

import static org.junit.Assert.assertEquals;

import java.io.StringWriter;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.List;

import javax.persistence.EntityManager;
import javax.persistence.EntityManagerFactory;
import javax.persistence.Query;

import org.docx4j.TextUtils;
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
import com.fuse.reporting.DocxUtils;
import com.fuse.reporting.GenerateReport;

/**
 * Issue #160: the paragraph right after ${fiEnd} or ${end-section} is not
 * part of the block. It was taken as the block's last paragraph: it came
 * out once per finding, an empty section took it away with it, and a
 * template ending right at the marker failed with an
 * IndexOutOfBoundsException.
 */
public class DocxFindingsLoopTest {

	@Test
	public void paragraphAfterFiEndIsNotRepeated() throws Exception {
		List<String> report = generate(2,
				"Findings", "${fiBegin}", "${vulnName}", "${fiEnd}", "Appendix");
		assertEquals(Arrays.asList("Findings", "Issue 1", "Issue 2", "Appendix"), report);
	}

	@Test
	public void templateCanEndAtFiEnd() throws Exception {
		List<String> report = generate(2,
				"Findings", "${fiBegin}", "${vulnName}", "${fiEnd}");
		assertEquals(Arrays.asList("Findings", "Issue 1", "Issue 2"), report);
	}

	@Test
	public void emptySectionKeepsTheParagraphAfterIt() throws Exception {
		List<String> report = generate(0,
				"Intro", "${if-section}", "Findings", "${end-section}", "Appendix");
		assertEquals(Arrays.asList("Intro", "Appendix"), report);
	}

	@Test
	public void emptySectionAtTheEndIsRemoved() throws Exception {
		List<String> report = generate(0,
				"Intro", "${if-section}", "Findings", "${end-section}");
		assertEquals(Arrays.asList("Intro"), report);
	}

	// builds a report from one paragraph per string and returns the text
	// of each top-level element of the result
	private static List<String> generate(int vulnCount, String... paragraphs) throws Exception {
		WordprocessingMLPackage mlp = WordprocessingMLPackage.createPackage();
		for (String p : paragraphs) {
			mlp.getMainDocumentPart().addParagraphOfText(p);
		}

		EntityManagerFactory emf = Mockito.mock(EntityManagerFactory.class);
		EntityManager em = Mockito.mock(EntityManager.class);
		Query query = Mockito.mock(Query.class);
		Mockito.when(emf.createEntityManager()).thenReturn(em);
		Mockito.when(em.createQuery("from AppStore order by order")).thenReturn(query);
		Mockito.when(query.getResultList()).thenReturn(new ArrayList<AppStore>());

		DocxUtils genDoc = new DocxUtils(emf, mlp, buildAssessment(vulnCount));
		genDoc.FONT = "Calibri";
		mlp = genDoc.generateDocx("p { margin: 0; }");

		List<String> text = new ArrayList<>();
		for (Object o : mlp.getMainDocumentPart().getContent()) {
			StringWriter w = new StringWriter();
			TextUtils.extractText(o, w);
			text.add(w.toString());
		}
		return text;
	}

	private static Assessment buildAssessment(int vulnCount) {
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
		for (long id = 1; id <= vulnCount; id++) {
			Vulnerability v = new Vulnerability();
			v.setLevels(levels);
			v.setId(id);
			v.setName("Issue " + id);
			v.setImpact(3l);
			v.setLikelyhood(3l);
			v.setOverall(3l);
			v.setTracking("VID-" + id);
			v.setAssessmentId(1l);
			v.setCustomFields(new ArrayList<CustomField>());
			v.setDescription("<p>Desc " + id + "</p>");
			v.setRecommendation("<p>Rec " + id + "</p>");
			assessment.getVulns().add(v);
		}
		return assessment;
	}
}
