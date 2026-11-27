package dev.codeatlas.engine.inventory;

import java.io.IOException;
import java.io.InputStream;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.ArrayList;
import java.util.List;
import java.util.Optional;
import java.util.regex.Matcher;
import java.util.regex.Pattern;
import javax.xml.XMLConstants;
import javax.xml.parsers.DocumentBuilder;
import javax.xml.parsers.DocumentBuilderFactory;
import org.w3c.dom.Document;
import org.w3c.dom.Element;
import org.w3c.dom.Node;
import org.xml.sax.ErrorHandler;
import org.xml.sax.SAXParseException;

/**
 * Reads build metadata as <em>data</em>. Build files are never executed (decision #4), and they are
 * untrusted input: XML parsing has DTDs and external entities disabled, and all reads are size-capped.
 */
final class BuildFileParser {

    static final long MAX_BUILD_FILE_BYTES = 1024 * 1024;

    private static final Pattern GRADLE_INCLUDE =
            Pattern.compile("(?m)^\\s*include\\s*\\(?((?:\\s*['\"][^'\"\\n]+['\"]\\s*,?)+)\\s*\\)?");
    private static final Pattern QUOTED = Pattern.compile("['\"]([^'\"\\n]+)['\"]");
    private static final Pattern GRADLE_ROOT_NAME =
            Pattern.compile("(?m)^\\s*rootProject\\.name\\s*=\\s*['\"]([^'\"\\n]+)['\"]");

    private BuildFileParser() {
    }

    record MavenModel(Optional<String> artifactId, List<String> modules) {
    }

    record GradleSettings(Optional<String> rootProjectName, List<String> includes) {
    }

    static MavenModel parseMaven(Path pom) {
        try {
            if (Files.size(pom) > MAX_BUILD_FILE_BYTES) {
                return new MavenModel(Optional.empty(), List.of());
            }
            Document doc;
            try (InputStream in = Files.newInputStream(pom)) {
                doc = secureBuilder().parse(in);
            }
            Element project = doc.getDocumentElement();
            Optional<String> artifactId = Optional.empty();
            List<String> modules = new ArrayList<>();
            for (Node n = project.getFirstChild(); n != null; n = n.getNextSibling()) {
                if (!(n instanceof Element el)) {
                    continue;
                }
                switch (localName(el)) {
                    case "artifactId" -> artifactId = Optional.of(el.getTextContent().trim()).filter(s -> !s.isEmpty());
                    case "modules" -> {
                        for (Node m = el.getFirstChild(); m != null; m = m.getNextSibling()) {
                            if (m instanceof Element mod && localName(mod).equals("module")) {
                                String value = mod.getTextContent().trim();
                                if (!value.isEmpty()) {
                                    modules.add(value);
                                }
                            }
                        }
                    }
                    default -> { }
                }
            }
            return new MavenModel(artifactId, modules);
        } catch (Exception malformedOrUnreadable) {
            // A broken pom must not fail the inventory; the module is still recorded by its directory.
            return new MavenModel(Optional.empty(), List.of());
        }
    }

    static GradleSettings parseGradleSettings(Path settings) {
        try {
            if (Files.size(settings) > MAX_BUILD_FILE_BYTES) {
                return new GradleSettings(Optional.empty(), List.of());
            }
            String text = Files.readString(settings, StandardCharsets.UTF_8);
            List<String> includes = new ArrayList<>();
            Matcher include = GRADLE_INCLUDE.matcher(text);
            while (include.find()) {
                Matcher quoted = QUOTED.matcher(include.group(1));
                while (quoted.find()) {
                    includes.add(quoted.group(1));
                }
            }
            Matcher root = GRADLE_ROOT_NAME.matcher(text);
            return new GradleSettings(root.find() ? Optional.of(root.group(1)) : Optional.empty(), includes);
        } catch (IOException | RuntimeException unreadable) {
            return new GradleSettings(Optional.empty(), List.of());
        }
    }

    private static DocumentBuilder secureBuilder() throws Exception {
        DocumentBuilderFactory f = DocumentBuilderFactory.newInstance();
        f.setNamespaceAware(true);
        f.setFeature(XMLConstants.FEATURE_SECURE_PROCESSING, true);
        f.setFeature("http://apache.org/xml/features/disallow-doctype-decl", true);
        f.setFeature("http://xml.org/sax/features/external-general-entities", false);
        f.setFeature("http://xml.org/sax/features/external-parameter-entities", false);
        f.setFeature("http://apache.org/xml/features/nonvalidating/load-external-dtd", false);
        f.setAttribute(XMLConstants.ACCESS_EXTERNAL_DTD, "");
        f.setAttribute(XMLConstants.ACCESS_EXTERNAL_SCHEMA, "");
        f.setXIncludeAware(false);
        f.setExpandEntityReferences(false);
        DocumentBuilder builder = f.newDocumentBuilder();
        builder.setErrorHandler(new ErrorHandler() {
            @Override
            public void warning(SAXParseException e) {
            }

            @Override
            public void error(SAXParseException e) throws SAXParseException {
                throw e;
            }

            @Override
            public void fatalError(SAXParseException e) throws SAXParseException {
                throw e;
            }
        });
        return builder;
    }

    private static String localName(Element el) {
        return el.getLocalName() != null ? el.getLocalName() : el.getNodeName();
    }
}
