package com.fuse.utils;

import java.io.ByteArrayInputStream;
import java.io.ByteArrayOutputStream;
import java.io.File;
import java.io.FileInputStream;
import java.io.IOException;
import java.io.InputStream;
import java.io.UnsupportedEncodingException;
import java.net.Authenticator;
import java.net.HttpURLConnection;
import java.net.InetSocketAddress;
import java.net.MalformedURLException;
import java.net.PasswordAuthentication;
import java.net.Proxy;
import java.net.URL;
import java.nio.file.Path;
import java.nio.file.Paths;
import java.nio.charset.StandardCharsets;
import java.security.MessageDigest;
import java.security.GeneralSecurityException;
import java.security.NoSuchAlgorithmException;
import java.security.SecureRandom;
import java.security.spec.KeySpec;
import java.time.LocalDateTime;
import java.time.ZoneId;
import java.time.format.DateTimeFormatter;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.Calendar;
import java.util.Collections;
import java.util.Date;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.Properties;
import java.util.Scanner;
import java.util.TreeMap;
import java.util.UUID;
import java.util.jar.Manifest;
import java.util.regex.Matcher;
import java.util.regex.Pattern;
import java.util.stream.Collectors;
import java.util.zip.ZipEntry;
import java.util.zip.ZipInputStream;

import javax.crypto.Cipher;
import javax.crypto.SecretKey;
import javax.crypto.SecretKeyFactory;
import javax.crypto.spec.GCMParameterSpec;
import javax.crypto.spec.PBEKeySpec;
import javax.crypto.spec.SecretKeySpec;
import org.apache.struts2.ServletActionContext;
import javax.persistence.EntityManager;
import javax.servlet.ServletContext;
import javax.servlet.http.HttpServletRequest;

import org.apache.commons.codec.binary.Base64;
import org.apache.commons.codec.binary.Hex;
import org.apache.commons.io.IOUtils;
import org.json.simple.JSONArray;
import org.json.simple.JSONObject;
import org.json.simple.parser.JSONParser;
import org.json.simple.parser.ParseException;
import org.owasp.html.HtmlPolicyBuilder;
import org.owasp.html.PolicyFactory;
import org.w3c.tidy.Tidy;

import com.fuse.dao.Assessment;
import com.fuse.dao.Category;
import com.fuse.dao.CustomField;
import com.fuse.dao.CustomType;
import com.fuse.dao.DefaultVulnerability;
import com.fuse.dao.HibHelper;
import com.fuse.dao.ReportOptions;
import com.fuse.dao.RiskLevel;
import com.fuse.dao.Vulnerability;
import com.fuse.dao.CustomType;

import org.commonmark.Extension;
import org.commonmark.ext.autolink.AutolinkExtension;
import org.commonmark.ext.gfm.strikethrough.StrikethroughExtension;
import org.commonmark.ext.gfm.tables.TablesExtension;
import org.commonmark.ext.ins.InsExtension;
import org.commonmark.node.*;
import org.commonmark.parser.IncludeSourceSpans;
import org.commonmark.parser.Parser;
import org.commonmark.renderer.html.HtmlRenderer;

public class FSUtils {
	private static final SecureRandom SECURE_RANDOM = new SecureRandom();

	public static String generatePasswd() {
		String chars = "abcdefghijklmnopqrstuvwxyz0123456789";
		StringBuilder sb = new StringBuilder(32);
		for (int i = 0; i < 32; i++) {
			sb.append(chars.charAt(SECURE_RANDOM.nextInt(chars.length())));
		}
		return sb.toString();
	}

	private static String INPUT = "Unvalidated Input";
	private static String SERVER = "Server Misconfiguration";
	private static String CRYPTO = "Weak Cryptography";
	private static String DATAEX = "Data Exposure";
	private static String ACCESS = "Broken Access Control and Session Management";
	private static String PUBLIC = "Publicly Known Vulnerability";
	private static String OUTDATED = "Outdated Libraries and Components";
	private static String UNKNOWN = "Uncategorized";

	public static String jtidy(String html) {
		
        MethodProfiler.ProfileContext context = MethodProfiler.start("FSUtils", "jtidy");
        try {
			// figures seems to kill the whole message.
			//html = html.replaceAll("<(/)?figure>", "");
        	if(!html.contains("<")) {
        		return html;
        	}

			Tidy tidy = new Tidy();
			InputStream stream = new ByteArrayInputStream(html.getBytes(StandardCharsets.UTF_8));
			// tidy.setXmlOut(true);
			tidy.setQuiet(true);
			tidy.setWord2000(false);
			tidy.setQuoteAmpersand(true);
			tidy.setQuoteMarks(true);
			tidy.setQuoteNbsp(true);
			tidy.setTidyMark(false);
			tidy.setShowErrors(0);
			tidy.setShowWarnings(false);
			tidy.setWraplen(0);
			tidy.setWrapAttVals(false);
			tidy.setPrintBodyOnly(true);
			tidy.setXHTML(true);

			tidy.setOutputEncoding("UTF-8");
			tidy.setInputEncoding("UTF-8");
			ByteArrayOutputStream baos = new ByteArrayOutputStream();

			tidy.parse(stream, baos);
			try {
				String out = new String(baos.toByteArray(), "UTF-8");
				out = out.replaceAll("&nbsp;", " ");
				ArrayList<String> updated = new ArrayList<String>();
				Boolean preSection=false;
				for (String line : out.split("\n")) {
					//line = line.replaceAll("^[ ]+", "");
					if(line.contains("<code>")) {
						preSection = true;
					}
					if (line.contains("</code>")) {
						preSection = false;
					}
					if(preSection) {
						line = line + "\n";
					}
					updated.add(line);
				}
				out = String.join("", updated);

				return out;
			} catch (UnsupportedEncodingException e) {
				e.printStackTrace();
				return new String(baos.toByteArray());
			}
        }finally {
        	context.end();
        }
	}

	private static final Pattern IMG_SRC = Pattern.compile("\\ssrc\\s*=\\s*", Pattern.CASE_INSENSITIVE);
	// the editor adds this to every img it holds; it was never typed
	private static final Pattern EDITOR_IMG_ATTR = Pattern
			.compile("\\scontenteditable\\s*=\\s*(?:\"false\"|'false'|false)", Pattern.CASE_INSENSITIVE);
	// the only sources an image in saved content can be loaded from: a
	// stored screenshot, an inline image, or an absolute web address
	private static final String[] PICTURE_SOURCES = { "getImage?", "data:image/", "http://", "https://" };

	/**
	 * Rewrites every img whose src is not one of {@link #PICTURE_SOURCES} as
	 * escaped text. Such a tag is never a picture. It is what an example
	 * payload quoted in a finding looks like ({@code <img src=a>}) once the
	 * Markdown editor or the API has taken it for markup: saved as a tag it
	 * shows as a broken image and the report converter cannot load it. Saved
	 * as text it can be read, in the editor and in the report.
	 * <p>
	 * sanitizeHTML runs this twice. Before the policy, so the payload is
	 * kept as it was written, handler included: as text it cannot run, and
	 * the policy would remove the handler or the whole tag. After the
	 * policy, for any img the first pass did not recognise.
	 */
	static String imagesThatAreNotPicturesToText(String html) {
		if (html == null || html.indexOf('<') == -1) {
			return html;
		}
		StringBuilder out = null;
		int last = 0;
		// A plain scan, not a regular expression: this runs on what the
		// user sent, and a pattern for "<img ... >" backtracks badly on
		// many unclosed "<img". Each character is looked at once here.
		int from = 0;
		while (true) {
			int start = indexOfImgTag(html, from);
			if (start == -1) {
				break;
			}
			int close = html.indexOf('>', start);
			if (close == -1) {
				// no tag can end after this point
				break;
			}
			int end = close + 1;
			from = end;
			if (isPicture(html, start, end)) {
				continue;
			}
			if (out == null) {
				out = new StringBuilder(html.length() + 64);
			}
			out.append(html, last, start);
			// the same character references the policy writes for text, so
			// saving the result again leaves it unchanged
			String tag = EDITOR_IMG_ATTR.matcher(html.substring(start, end)).replaceAll("");
			for (int i = 0; i < tag.length(); i++) {
				char c = tag.charAt(i);
				switch (c) {
				case '<': out.append("&lt;"); break;
				case '>': out.append("&gt;"); break;
				case '"': out.append("&#34;"); break;
				case '\'': out.append("&#39;"); break;
				case '=': out.append("&#61;"); break;
				case '+': out.append("&#43;"); break;
				case '`': out.append("&#96;"); break;
				case '@': out.append("&#64;"); break;
				default: out.append(c);
				}
			}
			last = end;
		}
		if (out == null) {
			return html;
		}
		return out.append(html, last, html.length()).toString();
	}

	// the next "<img" that starts a tag: followed by something that is not
	// part of a name, so "<image" and "<imgs" are not matched
	private static int indexOfImgTag(String html, int from) {
		int at = from;
		while (true) {
			at = html.indexOf('<', at);
			if (at == -1 || at + 4 > html.length()) {
				return -1;
			}
			if (html.regionMatches(true, at + 1, "img", 0, 3)) {
				if (at + 4 == html.length()) {
					return -1;
				}
				char next = html.charAt(at + 4);
				if (!Character.isLetterOrDigit(next) && next != '_') {
					return at;
				}
			}
			at++;
		}
	}

	// works on offsets: an inline image can be megabytes long and is never copied
	private static boolean isPicture(String html, int tagStart, int tagEnd) {
		Matcher src = IMG_SRC.matcher(html).region(tagStart, tagEnd);
		if (!src.find()) {
			return false;
		}
		int start = src.end();
		if (start < tagEnd && (html.charAt(start) == '"' || html.charAt(start) == '\'')) {
			start++;
		}
		while (start < tagEnd && Character.isWhitespace(html.charAt(start))) {
			start++;
		}
		for (String prefix : PICTURE_SOURCES) {
			int after = start + prefix.length();
			if (html.regionMatches(true, start, prefix, 0, prefix.length()) && after < tagEnd
					&& "\"'> \t\r\n".indexOf(html.charAt(after)) == -1) {
				return true;
			}
		}
		return false;
	}

	public static String sanitizeHTML(String html) {
		PolicyFactory policyBuilder = new HtmlPolicyBuilder().allowAttributes("src").onElements("img")
				.allowUrlProtocols("data", "http", "https").allowAttributes("href").onElements("a")
				.allowAttributes("src", "width", "height", "controls").onElements("video")
				.allowAttributes("style", "class", "colspan").onElements("a", "label", "h1", "h2", "h3", "h4", "h5", "h6", "p", "i", "b", "u", "strong", "em",
						"small", "big", "pre", "code", "cite", "samp", "sub", "sup", "strike", "center", "blockquote",
						"hr", "br", "col", "font", "div", "img", "ul", "ol", "li", "dd", "dt", "dl", "tbody", "thead",
						"tfoot", "table", "td", "th", "tr", "colgroup", "fieldset", "legend", "span", "backquote")
				.allowAttributes("data-changedata", "data-cid", "data-last-change-time", "data-time", "data-userid",
						"data-username", "title").onElements("span")
				.allowAttributes("border", "cellpadding", "cellspacing", "style", "class", "colspan").onElements("table")
				.allowStandardUrlProtocols()
				.allowElements("a", "label", "h1", "h2", "h3", "h4", "h5", "h6", "p", "i", "b", "u", "strong", "em",
						"small", "big", "pre", "code", "cite", "samp", "sub", "sup", "strike", "center", "blockquote",
						"hr", "br", "col", "font", "div", "img", "ul", "ol", "li", "dd", "dt", "dl", "tbody", "thead",
						"tfoot", "table", "td", "th", "tr", "colgroup", "fieldset", "legend", "del", "ins", "figure",
						"span", "figcaption", "ins")
				.toFactory();
		// An img that is not a real picture is kept as text, as written.
		// Escaped before the policy runs, so its handler is still there to
		// read; escaped again after, in case the policy built an img the
		// first pass did not see.
		String sanitized = imagesThatAreNotPicturesToText(
				policyBuilder.sanitize(imagesThatAreNotPicturesToText(html)));

		/// Adding regex for MS Word table copy and paste that mess everything up.
		return sanitized.replaceAll("(style=\".*? )(windowtext)", "$1").replaceAll("style=\"line-height:normal\"", "");

	}

	/**
	 * True when a value contains characters that could open an HTML tag. Used to
	 * reject plain-text settings (titles, type names) that are later shown in the
	 * UI. Output encoding is still applied at render time; this is defence in depth.
	 */
	/**
	 * Returns the uploaded file after checking it really is a multipart temp file that
	 * Struts wrote under the servlet temp directory (or java.io.tmpdir when no servlet
	 * context is available, e.g. in unit tests). Struts already decides where uploads
	 * land, so this is defence in depth: it pins the path we read to the upload area
	 * and makes that visible to static analysis.
	 */
	public static File checkUploadedFile(File upload) throws IOException {
		if (upload == null) {
			throw new IOException("No file uploaded");
		}
		Path real = upload.toPath().toRealPath();
		for (Path base : uploadDirectories()) {
			if (real.startsWith(base)) {
				return real.toFile();
			}
		}
		throw new IOException("Uploaded file is outside the upload directory");
	}

	private static List<Path> uploadDirectories() {
		List<Path> dirs = new ArrayList<>();
		try {
			ServletContext ctx = ServletActionContext.getServletContext();
			Object tmp = ctx == null ? null : ctx.getAttribute("javax.servlet.context.tempdir");
			if (tmp instanceof File) {
				dirs.add(((File) tmp).toPath().toRealPath());
			}
		} catch (Exception ignore) {
			// no action context (unit tests, background threads)
		}
		try {
			dirs.add(Paths.get(System.getProperty("java.io.tmpdir")).toRealPath());
		} catch (Exception ignore) {
		}
		return dirs;
	}

	/**
	 * Base URL for links we email out (password resets, invitations). Taken from
	 * FACTION_BASE_URL, then FACTION_OAUTH_CALLBACK, which SSO deployments already
	 * set to the public address. Only when neither is configured does it fall back
	 * to the request, whose Host header a sender controls, so set one of them in
	 * any deployment that sends mail.
	 */
	public static String publicBaseUrl(HttpServletRequest request) {
		String configured = getEnv("FACTION_BASE_URL");
		if (configured.isEmpty()) {
			configured = getEnv("FACTION_OAUTH_CALLBACK");
		}
		String base;
		if (!configured.isEmpty()) {
			base = configured.trim();
		} else {
			String url = request.getRequestURL().toString();
			String uri = request.getRequestURI();
			if (uri != null && url.endsWith(uri)) {
				url = url.substring(0, url.length() - uri.length());
			}
			base = url + (request.getContextPath() == null ? "" : request.getContextPath());
		}
		while (base.endsWith("/")) {
			base = base.substring(0, base.length() - 1);
		}
		return base;
	}

	public static boolean containsHTML(String value) {
		return value != null && (value.indexOf('<') >= 0 || value.indexOf('>') >= 0);
	}

	public static String sanitizeGUID(String guid) {
		String regexGUID = "^[0-9a-zA-Z\\-].*$";
		Matcher guids = Pattern.compile(regexGUID).matcher(guid);
		if (guids.find())
			return guids.group();
		else
			return "";

	}

	public static String sanitizeMongo(String input) {
		if (input == null) return "";
		return input.replaceAll("([+?*^${}()|\\[\\]\\\\])", "\\\\$1");
	}

	public static boolean checkEmail(String email) {
		String emailRegex = "[A-Z0-9a-z._%+-]+@[A-Za-z0-9.-]+\\.[A-Za-z]{2,6}";
		Matcher match = Pattern.compile(emailRegex).matcher(email);
		return match.matches();

	}

	public static List<Vulnerability> sortVulns(List<Vulnerability> vulns) {
		if (vulns == null)
			return new ArrayList<Vulnerability>();

		TreeMap<Long, Vulnerability> sorted = new TreeMap<Long, Vulnerability>();
		for (Vulnerability v : vulns) {
			sorted.put(v.getOverall(), v);
		}
		return new ArrayList<Vulnerability>(sorted.values());

	}

	public static List<Assessment> sortUniqueAssessment(List<Assessment> asmts) {
		if (asmts == null)
			return new ArrayList<Assessment>();
		TreeMap<String, Assessment> sorted = new TreeMap<String, Assessment>();
		for (Assessment a : asmts) {
			sorted.put(a.getAppId(), a);
		}
		return new ArrayList<Assessment>(sorted.values());

	}

	public static void importVulnDB(String proxyurl, int port, String username, String password, EntityManager em)
			throws IOException, ParseException {

		// Create the default Categories
		createCategories(em);
		// Load external resource of vulnerability data.
		String vdbzip = "https://codeload.github.com/factionsecurity/data/zip/master";
		URL obj = new URL(vdbzip);
		HttpURLConnection conn = null;
		if (proxyurl != null) {

			Proxy proxy = new Proxy(Proxy.Type.HTTP, new InetSocketAddress(proxyurl, port));
			if (username != null) {
				Authenticator authenticator = new Authenticator() {

					public PasswordAuthentication getPasswordAuthentication() {
						return (new PasswordAuthentication("user", "password".toCharArray()));
					}
				};
				Authenticator.setDefault(authenticator);
			}
			conn = (HttpURLConnection) obj.openConnection(proxy);
		} else {

			conn = (HttpURLConnection) obj.openConnection();
		}

		InputStream is = conn.getInputStream();

		// Unzip the files into memory
		ZipInputStream zis = new ZipInputStream(is);

		ZipEntry entry;
		// Session s = HibHelper.getSessionFactory().openSession();

		while ((entry = zis.getNextEntry()) != null) {
			String name = entry.getName();
			// Only read files in the right path
			if (name.startsWith("data-master/db/") && entry.getSize() != 0l && !name.contains(".gitignore")) {
				byte[] file = new byte[(int) entry.getSize()];
				Scanner sc = new Scanner(zis);
				String jsonStr = "";
				while (sc.hasNextLine()) {
					jsonStr += sc.nextLine();
				}
				// convert new line chars to HTML
				jsonStr = jsonStr.replaceAll("(\\\\n)", "<br/>");

				// parse the json files.
				JSONObject json = (JSONObject) new JSONParser().parse(jsonStr);

				List<Category> cats = (List<Category>) em.createQuery("from Category").getResultList();
				HashMap<String, Category> catmap = new HashMap<String, Category>();
				for (Category c : cats) {
					catmap.put(c.getName(), c);
				}
				String title = (String) json.get("title");
				// Input validation findings
				JSONArray tags = (JSONArray) json.get("tags");
				if (tags == null)
					tags = new JSONArray();
				JSONObject fix = (JSONObject) json.get("fix");
				Object ref = json.get("references");

				DefaultVulnerability dv = (DefaultVulnerability) em
						.createQuery("from DefaultVulnerability where name = :name").setParameter("name", title)
						.getResultList().stream().findFirst().orElse(null);
				if (dv == null)
					dv = new DefaultVulnerability();

				dv.setName(title);
				dv.setDescription(
						getDescriptionFromVulnDB((String) (((JSONObject) json.get("description")).get("$ref"))));

				if (ref != null) {
					String addRef = dv.getDescription() + "<br><br/><b>References:</b><br/>";
					if (ref.getClass().getName().contains("JSONArray")) {
						JSONArray ja = (JSONArray) ref;
						for (int i = 0; i < ja.size(); i++) {
							String url = (String) ((JSONObject) ja.get(i)).get("url");
							String t = (String) ((JSONObject) ja.get(i)).get("title");
							addRef += "<a href='" + url + "'>" + t + "</a><br/>";
						}
					} else {
						String url = (String) ((JSONObject) ref).get("url");
						String t = (String) ((JSONObject) ref).get("title");
						addRef += "<a href='" + url + "'>" + t + "</a><br/>";
					}
					dv.setDescription(addRef);

				}
				dv.setRecommendation(getFixFromVulnDB((String) (((JSONObject) fix.get("guidance")).get("$ref"))));

				dv.setOverall(setSeverity((String) json.get("severity")));
				dv.setLikelyhood(setSeverity((String) json.get("severity")));
				dv.setImpact(setSeverity((String) json.get("severity")));

				if (tags.contains("session") || tags.contains("authentication"))
					dv.setCategory(catmap.get(ACCESS));
				else if (tags.contains("injection") || tags.contains("xss"))
					dv.setCategory(catmap.get(INPUT));
				else if (tags.contains("csrf"))
					dv.setCategory(catmap.get(ACCESS));
				else if (tags.contains("options"))
					dv.setCategory(catmap.get(SERVER));
				else if (tags.contains("common"))
					dv.setCategory(catmap.get(SERVER));
				else if (title.contains("cookie"))
					dv.setCategory(catmap.get(SERVER));
				else if (title.contains("disclosure") || title.contains("disclosed"))
					dv.setCategory(catmap.get(DATAEX));
				else if (tags.contains("path"))
					dv.setCategory(catmap.get(SERVER));
				else if (tags.contains("upload"))
					dv.setCategory(catmap.get(INPUT));
				else if (title.contains("header"))
					dv.setCategory(catmap.get(SERVER));
				else if (tags.contains("server"))
					dv.setCategory(catmap.get(SERVER));
				else if (title.contains("Insecure client-access policy"))
					dv.setCategory(catmap.get(SERVER));
				else if (title.contains("Allow-Origin header"))
					dv.setCategory(catmap.get(SERVER));
				else if (title.contains("Insecure cross-domain policy"))
					dv.setCategory(catmap.get(SERVER));
				else if (tags.contains("resource"))
					dv.setCategory(catmap.get(SERVER));
				else if (title.contains("auto-complete"))
					dv.setCategory(catmap.get(DATAEX));
				else if (tags.contains("unencrypted") || tags.contains("ssl") || tags.contains("certificate") || tags.contains("cryptography"))
					dv.setCategory(catmap.get(CRYPTO));
				else if (title.contains("XML External Entity"))
					dv.setCategory(catmap.get(INPUT));
				else if (title.contains("configuration"))
					dv.setCategory(catmap.get(SERVER));
				else if (tags.contains("bash"))
					dv.setCategory(catmap.get(SERVER));
				else if (tags.contains("information leak"))
					dv.setCategory(catmap.get(DATAEX));
				else if (tags.contains("credentials"))
					dv.setCategory(catmap.get(ACCESS));
				else if (tags.contains("known cve"))
					dv.setCategory(catmap.get(PUBLIC));
				else if (tags.contains("outdated components"))
					dv.setCategory(catmap.get(OUTDATED));
				else
					dv.setCategory(catmap.get(UNKNOWN));
				em.persist(dv);
				/*
				 * s.getTransaction().begin(); s.save(dv); s.getTransaction().commit();
				 */

			}

		}

	}

	private static int setSeverity(String sev) {
		if (sev.equals("critical"))
			return 5;
		else if (sev.equals("high"))
			return 4;
		else if (sev.equals("medium"))
			return 3;
		else if (sev.equals("low"))
			return 2;
		else if (sev.equals("informational"))
			return 0;
		else if (sev.equals("recommended"))
			return 1;
		else
			return 0;
	}

	private static String convertVDBText(Object text) {
		if (text.getClass().getName().contains("String"))
			return (String) text;
		else {
			String response = "";
			for (int i = 0; i < ((JSONArray) text).size(); i++) {
				response += (String) ((JSONArray) text).get(i) + " ";

			}
			return response;
		}
	}

	private static void createCategories(EntityManager em) {
		// Session s = HibHelper.getSessionFactory().openSession();

		List<String> defaults = new ArrayList<String>();
		defaults.add(INPUT);
		defaults.add(SERVER);
		defaults.add(CRYPTO);
		defaults.add(DATAEX);
		defaults.add(ACCESS);
		defaults.add(PUBLIC);
		defaults.add(UNKNOWN);
		defaults.add(OUTDATED);
		List<Category> cats = (List<Category>) em.createQuery("from Category").getResultList();

		for (String name : defaults) {
			boolean found = false;
			for (Category c : cats) {
				if (c.getName().equals(name)) {
					found = true;
					break;
				}
			}
			if (!found) {
				Category newCat = new Category();
				newCat.setName(name);
				em.persist(newCat);
				/*
				 * s.getTransaction().begin(); s.save(newCat); s.getTransaction().commit();
				 */

			}

		}

	}

	// ---------------------------------------------------------------------
	// Symmetric encryption of stored secrets (SMTP/LDAP passwords, API keys,
	// keystores, report passwords). The key is derived from FACTION_SECRET_KEY.
	//
	// Current format ("v2"):  $AESGCM$ + base64( salt[16] || iv[12] || AES-GCM ciphertext+tag )
	//   - a fresh random salt and IV are generated for every value, so identical
	//     plaintexts never produce identical ciphertexts and the PBKDF2 salt is
	//     never reused.
	// Legacy format (pre 1.8.14): base64( AES/ECB ciphertext ) with a constant
	//   PBKDF2 salt. It is still *read* so that values already in the database
	//   keep working; it is never written. Values are re-encrypted in the new
	//   format the next time they are saved.
	// ---------------------------------------------------------------------
	private static final String GCM_PREFIX = "$AESGCM$";
	private static final int GCM_SALT_LENGTH = 16;
	private static final int GCM_IV_LENGTH = 12;
	private static final int GCM_TAG_BITS = 128;
	private static final int PBKDF2_ITERATIONS = 65536;
	private static final int AES_KEY_BITS = 256;
	private static final byte[] LEGACY_SALT = "f04ce910-bedb-4d8f-a023-4d2441dc0fba".getBytes();

	private static SecretKey deriveKey(byte[] salt) throws GeneralSecurityException {
		String secret = getEnv("FACTION_SECRET_KEY");
		if (secret == null || secret.isEmpty()) {
			throw new IllegalStateException("FACTION_SECRET_KEY is not set");
		}
		MessageDigest md = MessageDigest.getInstance("SHA-256");
		byte[] hash = md.digest(secret.getBytes(StandardCharsets.UTF_8));
		char[] b64hash = Base64.encodeBase64String(hash).toCharArray();

		SecretKeyFactory factory = SecretKeyFactory.getInstance("PBKDF2WithHmacSHA256");
		KeySpec spec = new PBEKeySpec(b64hash, salt, PBKDF2_ITERATIONS, AES_KEY_BITS);
		SecretKey tmp = factory.generateSecret(spec);
		return new SecretKeySpec(tmp.getEncoded(), "AES");
	}

	private static String encryptToString(byte[] plaintext) throws GeneralSecurityException {
		SecureRandom random = new SecureRandom();
		byte[] salt = new byte[GCM_SALT_LENGTH];
		byte[] iv = new byte[GCM_IV_LENGTH];
		random.nextBytes(salt);
		random.nextBytes(iv);

		Cipher cipher = Cipher.getInstance("AES/GCM/NoPadding");
		cipher.init(Cipher.ENCRYPT_MODE, deriveKey(salt), new GCMParameterSpec(GCM_TAG_BITS, iv));
		byte[] ciphertext = cipher.doFinal(plaintext);

		byte[] out = new byte[GCM_SALT_LENGTH + GCM_IV_LENGTH + ciphertext.length];
		System.arraycopy(salt, 0, out, 0, GCM_SALT_LENGTH);
		System.arraycopy(iv, 0, out, GCM_SALT_LENGTH, GCM_IV_LENGTH);
		System.arraycopy(ciphertext, 0, out, GCM_SALT_LENGTH + GCM_IV_LENGTH, ciphertext.length);
		return GCM_PREFIX + Base64.encodeBase64String(out);
	}

	private static byte[] decryptToBytes(String data) throws GeneralSecurityException {
		if (data == null) {
			throw new IllegalArgumentException("nothing to decrypt");
		}
		if (data.startsWith(GCM_PREFIX)) {
			byte[] raw = Base64.decodeBase64(data.substring(GCM_PREFIX.length()));
			int headerLength = GCM_SALT_LENGTH + GCM_IV_LENGTH;
			if (raw.length < headerLength + (GCM_TAG_BITS / 8)) {
				throw new GeneralSecurityException("ciphertext too short");
			}
			byte[] salt = Arrays.copyOfRange(raw, 0, GCM_SALT_LENGTH);
			byte[] iv = Arrays.copyOfRange(raw, GCM_SALT_LENGTH, headerLength);
			byte[] ciphertext = Arrays.copyOfRange(raw, headerLength, raw.length);

			Cipher cipher = Cipher.getInstance("AES/GCM/NoPadding");
			cipher.init(Cipher.DECRYPT_MODE, deriveKey(salt), new GCMParameterSpec(GCM_TAG_BITS, iv));
			return cipher.doFinal(ciphertext);
		}
		// Legacy AES/ECB value written by an earlier release. Read-only.
		Cipher cipher = Cipher.getInstance("AES/ECB/PKCS5Padding");
		cipher.init(Cipher.DECRYPT_MODE, deriveKey(LEGACY_SALT));
		return cipher.doFinal(Base64.decodeBase64(data));
	}

	public static String decryptPassword(String password) {
		try {
			return new String(decryptToBytes(password), StandardCharsets.UTF_8);
		} catch (Exception ex) {
			return "";
		}
	}

	public static byte[] decryptBytes(String data) {
		try {
			return decryptToBytes(data);
		} catch (Exception ex) {
			System.out.println(ex);
			return null;
		}
	}

	public static String md5hash(String data) {
		try {
			MessageDigest md;
			md = MessageDigest.getInstance("md5");
			byte[] hash = md.digest(data.getBytes());
			return Hex.encodeHexString( hash );
		} catch (NoSuchAlgorithmException e) {
			e.printStackTrace();
			return null;
		}
	}
	public static String md5hash(byte [] data) {
		try {
			MessageDigest md;
			md = MessageDigest.getInstance("md5");
			byte[] hash = md.digest(data);
			return Hex.encodeHexString( hash );
		} catch (NoSuchAlgorithmException e) {
			e.printStackTrace();
			return null;
		}
	}

	public static String encryptPassword(String password) {
		try {
			return encryptToString(password.getBytes(StandardCharsets.UTF_8));
		} catch (Exception ex) {
			ex.printStackTrace();
			return null;
		}
	}

	public static String encryptBytes(byte[] data) {
		try {
			return encryptToString(data);
		} catch (Exception ex) {
			ex.printStackTrace();
			return null;
		}
	}

	
	 /**
     * Creates ICS content for a calendar event
     */
    public static String createICSContent(String title, String description, String location,
                                         LocalDateTime startTime, LocalDateTime endTime,
                                         String organizer, String[] attendees) {
        
        StringBuilder ics = new StringBuilder();
        DateTimeFormatter formatter = DateTimeFormatter.ofPattern("yyyyMMdd'T'HHmmss'Z'");
        
        // Convert to UTC for ICS format
        if(startTime == null) {
        	startTime = LocalDateTime.now();
        }
        if(endTime == null) {
        	endTime = LocalDateTime.now();
        }
        String startUTC = startTime.atZone(ZoneId.systemDefault())
                                  .withZoneSameInstant(ZoneId.of("UTC"))
                                  .format(formatter);
        String endUTC = endTime.atZone(ZoneId.systemDefault())
                              .withZoneSameInstant(ZoneId.of("UTC"))
                              .format(formatter);
        String nowUTC = LocalDateTime.now().atZone(ZoneId.systemDefault())
                                          .withZoneSameInstant(ZoneId.of("UTC"))
                                          .format(formatter);
        
        // Generate unique ID
        
        String uid = UUID.randomUUID().toString() + "@factionsecurity.com";
        
        // Build ICS content
        ics.append("BEGIN:VCALENDAR\r\n");
        ics.append("VERSION:2.0\r\n");
        ics.append("PRODID:-//FACTIONSECURITYLLC//FACTION//EN\r\n");
        ics.append("METHOD:REQUEST\r\n");
        ics.append("CALSCALE:GREGORIAN\r\n");
        
        ics.append("BEGIN:VEVENT\r\n");
        ics.append("UID:").append(uid).append("\r\n");
        ics.append("DTSTAMP:").append(nowUTC).append("\r\n");
        ics.append("DTSTART:").append(startUTC).append("\r\n");
        ics.append("DTEND:").append(endUTC).append("\r\n");
        ics.append("SUMMARY:").append(escapeText(title)).append("\r\n");
        ics.append("DESCRIPTION:").append(escapeText(description)).append("\r\n");
        
        if (location != null && !location.trim().isEmpty()) {
            ics.append("LOCATION:").append(escapeText(location)).append("\r\n");
        }
        
        ics.append("ORGANIZER:MAILTO:").append(organizer).append("\r\n");
        
        // Add attendees
        if (attendees != null) {
            for (String attendee : attendees) {
                ics.append("ATTENDEE;CUTYPE=INDIVIDUAL;ROLE=REQ-PARTICIPANT;PARTSTAT=NEEDS-ACTION;")
                   .append("RSVP=TRUE:MAILTO:").append(attendee).append("\r\n");
            }
        }
        
        ics.append("STATUS:CONFIRMED\r\n");
        ics.append("SEQUENCE:0\r\n");
        ics.append("REQUEST-STATUS:2.0;Success\r\n");
        ics.append("END:VEVENT\r\n");
        ics.append("END:VCALENDAR\r\n");
        
        return ics.toString();
    }
    
    /**
     * Escapes special characters in ICS text fields
     */
    private static String escapeText(String text) {
        if (text == null) return "";
        return text.replace("\\", "\\\\")
                  .replace(",", "\\,")
                  .replace(";", "\\;")
                  .replace("\n", "\\n")
                  .replace("\r", "");
    }



	private static String getDescriptionFromVulnDB(String reference) {
		try {
			String reference_id = reference.replace("#/files/description/", "");
			URL url = new URL("https://raw.githubusercontent.com/factionsecurity/data/master/db/en/description/"
					+ reference_id + ".md");
			HttpURLConnection connection = (HttpURLConnection) url.openConnection();
			InputStream responseStream = connection.getInputStream();
			String contents = IOUtils.toString(responseStream, StandardCharsets.UTF_8);
			contents = convertFromMarkDown(contents);
			/// This line is because new lines show up string concatinated in the editor. 
			contents = contents.replaceAll("\n", " ");
			return contents; 
		} catch (MalformedURLException e) {
			e.printStackTrace();
			return "";
		} catch (IOException e) {
			e.printStackTrace();
			return "";
		}
	}

	private static String getFixFromVulnDB(String reference) {
		try {
			String reference_id = reference.replace("#/files/fix/", "");
			URL url;
			url = new URL(
					"https://raw.githubusercontent.com/factionsecurity/data/master/db/en/fix/" + reference_id + ".md");
			HttpURLConnection connection = (HttpURLConnection) url.openConnection();
			InputStream responseStream = connection.getInputStream();
			String contents = IOUtils.toString(responseStream, StandardCharsets.UTF_8);
			contents = convertFromMarkDown(contents);
			return contents; 
		} catch (MalformedURLException e) {
			e.printStackTrace();
			return "";
		} catch (IOException e) {
			e.printStackTrace();
			return "";
		}

	}
	
	public static String getEnv(String ENV_VAR) {
		String var = System.getenv(ENV_VAR);
		// Fall back to JVM system properties so tests (and other callers) can
		// inject values without needing real OS environment variables.
		if (var == null) {
			var = System.getProperty(ENV_VAR);
		}
		return var == null ? "" : var;
	}
	
	public static String getVersion(ServletContext servletContext) {
		InputStream inputStream = servletContext.getResourceAsStream("/META-INF/MANIFEST.MF");
		Manifest manifest;
		try {
			manifest = new Manifest(inputStream);
			return "Version " + manifest.getMainAttributes().getValue("Implementation-Version");
			
		} catch (IOException e) {
		} catch(Exception e) {
		}
		return "";
		
	}
	
	public static ReportOptions getOrCreateReportOptionsIfNotExist(EntityManager em) {
		ReportOptions RPO = (ReportOptions) em.createQuery("from ReportOptions").getResultList().stream()
		.findFirst().orElse(null);
		
		if (RPO == null) {
			HibHelper.getInstance().preJoin();
			em.joinTransaction();
			RPO = new ReportOptions();
			RPO.setFont("Arial");
			RPO.setSize("12px");
			RPO.setBodyCss(
					"body{ \r\n" +
							"    font-size: 15px; \r\n" +
							"} \r\n" +
							"figure{  \r\n" +
							"    text-align: center;  \r\n" +
							"    padding: 0px;  \r\n" +
							"    margin: 10px 0px;  \r\n" +
							"    display: inline-block; \r\n" +
							"    border: none; \r\n" +
							"} \r\n" +
							"img{ \r\n" +
							"    max-width: 600px; \r\n" +
							"    height: auto !important; \r\n" +
							"    display: block; \r\n" +
							"    margin: auto !important\r\n" +
							"} \r\n" +
							"p{ \r\n" +
							"    padding:0px !important; \r\n" +
							"    margin:0px !important; \r\n" +
							"    margin-bottom: 0px !important; \r\n" +
							"} \r\n" +
							"li{ \r\n" +
							"    margin-bottom: 10px !important; \r\n" +
							"} \r\n" +
							"code { \r\n" +
							"    font-family: monospace!important; \r\n" +
							"    color: #666; \r\n" +
							"    background-color: #eeeeee !important; \r\n" +
							"    border-radius: 6px !important; \r\n" +
							"    padding-left: 100px !important; \r\n" +
							"} \r\n" +
							"code span{ \r\n" +
							"    font-family: monospace!important; \r\n" +
							"    color: #666; \r\n" +
							"    background-color: #eeeeee !important; \r\n" +
							"    border-radius: 6px !important; \r\n" +
							"} \r\n" +
							"table {\r\n" +
							"    font-family: Arial, Helvetica, sans-serif;\r\n" +
							"    border-collapse: collapse;\r\n" +
							"    width: 100%;\r\n" +
							"    max-width: 480px;\r\n" +
							"}\r\n" +
							"td, th {\r\n" +
							"    border: 0.3px solid #acb9ca;\r\n" +
							"  	padding-left: 8px;\r\n" +
							"}\r\n" +
							"td div {\r\n" +
							"   word-break: break-all !important;\r\n" +
							"}\r\n" +
							"th {\r\n" +
							"  white-space: nowrap !important;\r\n" +
							"  background-color: #afbfcf;\r\n" +
							"  font-weight: normal;\r\n" +
							"}\r\n" +
							"pre{ \r\n" +
							"    background-color:#eeeeee !important; \r\n" +
							"    border:1px solid #cccccc !important; \r\n" +
							"    font-size:15px; \r\n" +
							"    padding: 10px 15px; \r\n" +
							"}\r\n" 
			);
			
			em.persist(RPO);
			HibHelper.getInstance().commit();
			}
		return RPO;
	}
	
	public static String convertFromMarkDown(String text) {
		try {
			List<Extension> extensions = Arrays.asList(TablesExtension.create());
			Parser parser = Parser.builder()
					.extensions(extensions)
					.build();
			Node document = parser.parse(text);
			HtmlRenderer renderer = HtmlRenderer.builder().extensions(extensions).build();
			String converted = renderer.render(document);
			converted = converted.replaceAll("\\+\\+([^+]+)\\+\\+", "<u>$1</u>"); // Allow for custom underline markdown
			converted += "<br/>";
			converted = converted.replaceAll("<br>", "\r\n").replaceAll("<br/>","\r\n");
			converted = converted.replaceAll("</p>\\s*<p>", "</p><p><br/></p><p>");
			return converted;
		} catch (Exception ex) {
			ex.printStackTrace();
			return text;
		}
	}
	public static Date getDue(EntityManager em, Date start, int Level){
		RiskLevel level = (RiskLevel)em.createQuery("from RiskLevel where riskId = :id")
				.setParameter("id", Level).getResultList()
				.stream().findFirst().orElse(null);
		if(level.getDaysTillDue() == null)
			return null;
		Calendar dueDate =  Calendar.getInstance();
		dueDate.setTime(start);
		dueDate.add(Calendar.DAY_OF_YEAR, level.getDaysTillDue());
		return dueDate.getTime();
	}
	
	public static Date getWarn(Date end,int days){
		Calendar dueDate =  Calendar.getInstance();
		dueDate.setTime(end);
		dueDate.add(Calendar.DAY_OF_YEAR, - days);
		return dueDate.getTime();
	}
	
	public static Date getWarning(EntityManager em, Date start, int Level){
		RiskLevel level = (RiskLevel)em.createQuery("from RiskLevel where riskId = :id")
				.setParameter("id", Level).getResultList()
				.stream().findFirst().orElse(null);
		if(level.getDaysTillWarning() == null)
			return null;
		Calendar dueDate =  Calendar.getInstance();
		dueDate.setTime(start);
		dueDate.add(Calendar.DAY_OF_YEAR, level.getDaysTillWarning());
		return dueDate.getTime();
	}
	
	public static String addBadge(String title, String color, String icon) {
		return String.format("<small class=\"badge badge-%s\"><i class=\"fa %s\"></i>%s</small>",
				color,
				icon,
				title);
	}
	
	public static void CheckForUpdatedCustomFields(Assessment assessment, EntityManager em) {
		
		if(assessment.isFinalized()) {
			return;
		}
		List<CustomType> types = em
				.createQuery("from CustomType where type = :variableType and (deleted IS NULL or deleted = false)")
				.setParameter("variableType", CustomType.ObjType.ASMT.getValue())
				.getResultList();


		if(CustomType.FieldType.values().length > 3) {
			types = types
				.stream()
				.filter( vType ->
					vType.getAssessmentTypes()
						.stream()
						.anyMatch( aType ->
							aType.getId().equals(assessment.getType().getId())
						))
				.collect(Collectors.toList());
		}
		final List<CustomField> fields = assessment.getCustomFields();

		final List<CustomType> filteredTypes = types;

		// Identify CustomFields that should be removed (no longer enabled for the assessment type)
		List<CustomField> fieldsToRemove = fields.stream()
				.filter( f -> !filteredTypes.stream().anyMatch(t -> t.equals( f.getType() )))
				.collect(Collectors.toList());

		// Find New Fields we need to add
		List<CustomType> newTypes = filteredTypes.stream()
				.filter( t -> !fields.stream().anyMatch(f -> f.getType().equals(t) ) )
				.collect(Collectors.toList());

		System.out.println("CustomFields to remove: " + fieldsToRemove.size());
		System.out.println("Found new CustomTypes to add : " + newTypes.size() );

		// Just return if there are no changes
		if(fieldsToRemove.isEmpty() && newTypes.isEmpty()) {
			System.out.println("No Custom Field Changes Found");
			return;
		}

		HibHelper.getInstance().preJoin();
		em.joinTransaction();

		// Remove fields that are no longer applicable - modify the existing collection in-place
		fields.removeAll(fieldsToRemove);

		// Create and add new fields directly to the existing collection
		for(CustomType type : newTypes) {
			CustomField newField = new CustomField();
			newField.setType(type);
			newField.setValue(type.getDefaultValue());
			em.persist(newField);
			fields.add(newField);
		}

		// Persist the assessment - the collection is already modified in-place
		em.persist(assessment);
		HibHelper.getInstance().commit();

		System.out.println("CustomFields Updated to " + fields.size() + " fields");
	}

}
