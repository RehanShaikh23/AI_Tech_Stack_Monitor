package com.techmonitor.service;

import com.fasterxml.jackson.core.*;
import com.fasterxml.jackson.databind.*;
import com.techmonitor.dto.Api.Dependency;
import java.io.*;
import java.util.*;
import java.util.regex.*;
import javax.xml.XMLConstants;
import javax.xml.parsers.DocumentBuilderFactory;
import lombok.RequiredArgsConstructor;
import org.springframework.http.HttpStatus;
import org.springframework.stereotype.Service;
import org.springframework.web.server.ResponseStatusException;
import org.w3c.dom.*;
import org.xml.sax.InputSource;
import org.xml.sax.helpers.DefaultHandler;

@Service
@RequiredArgsConstructor
public class DependencyParserService {
    private final ObjectMapper mapper;
    private static final Pattern EXACT = Pattern.compile("[vV]?[0-9][0-9a-zA-Z+._-]{0,98}");
    private static final Pattern FROM = Pattern.compile(
            "(?im)^\\s*FROM[ \\t]+(?:--platform=\\S+[ \\t]+)?([^\\s@]+?):([\\w.-]+)(?=\\s|$)");
    private static final Set<String> GROUPS = Set.of("dependencies", "devDependencies", "optionalDependencies", "peerDependencies");

    public List<Dependency> parse(String path, String source, String target) {
        try {
            return switch (path.substring(path.lastIndexOf('/') + 1)) {
                case "pom.xml" -> pom(path, source, target);
                case "package.json", "package-lock.json" -> npm(path, source, target);
                case "Dockerfile" -> docker(path, source, target);
                default -> List.of();
            };
        } catch (Exception ex) {
            throw new ResponseStatusException(HttpStatus.UNPROCESSABLE_ENTITY, "Invalid or unsafe dependency manifest");
        }
    }

    public static String canonical(String name) {
        return switch (name.toLowerCase(Locale.ROOT).trim()) {
            case "spring-boot", "spring boot" -> "spring boot";
            case "spring-security", "spring security" -> "spring security";
            case "spring-ai", "spring ai" -> "spring ai";
            case "hibernate-core", "hibernate-orm", "hibernate orm", "hibernate" -> "hibernate";
            case "aws sdk for java v2", "aws-sdk-java-v2", "aws sdk java v2" -> "aws sdk java v2";
            case "java", "openjdk", "eclipse-temurin" -> "openjdk";
            default -> name.toLowerCase(Locale.ROOT).trim();
        };
    }

    private String mavenName(String group, String artifact) {
        return switch (group) {
            case "org.springframework.boot" -> "spring boot";
            case "org.springframework.security" -> "spring security";
            case "org.springframework.ai" -> "spring ai";
            case "org.hibernate", "org.hibernate.orm" -> "hibernate";
            case "software.amazon.awssdk" -> "aws sdk java v2";
            default -> artifact;
        };
    }

    private Element child(Element parent, String name) {
        if (parent == null) return null;
        for (Node node = parent.getFirstChild(); node != null; node = node.getNextSibling()) {
            if (node instanceof Element e && name.equals(e.getLocalName())) return e;
        }
        return null;
    }

    private String value(Element element) {
        return element == null ? "" : element.getTextContent().trim();
    }

    private List<Dependency> pom(String path, String xml, String target) throws Exception {
        var factory = DocumentBuilderFactory.newInstance();
        factory.setNamespaceAware(true);
        factory.setFeature(XMLConstants.FEATURE_SECURE_PROCESSING, true);
        factory.setFeature("http://apache.org/xml/features/disallow-doctype-decl", true);
        factory.setAttribute(XMLConstants.ACCESS_EXTERNAL_DTD, "");
        factory.setAttribute(XMLConstants.ACCESS_EXTERNAL_SCHEMA, "");
        factory.setXIncludeAware(false);
        factory.setExpandEntityReferences(false);
        var builder = factory.newDocumentBuilder();
        builder.setErrorHandler(new DefaultHandler());
        var document = builder.parse(new InputSource(new StringReader(xml)));
        var root = document.getDocumentElement();
        var properties = child(root, "properties");
        String masked = Pattern.compile("(?s)<!--.*?-->|<!\\[CDATA\\[.*?]]>").matcher(xml)
                .replaceAll(m -> " ".repeat(m.group().length()));
        List<Dependency> result = new ArrayList<>();
        for (String kind : List.of("parent", "dependency", "plugin")) {
            var items = root.getElementsByTagNameNS("*", kind);
            for (int i = 0; i < items.getLength(); i++) {
                var item = (Element) items.item(i);
                String group = value(child(item, "groupId"));
                String artifact = value(child(item, "artifactId"));
                Element version = child(item, "version");
                if (group.isBlank() || artifact.isBlank() || version == null) continue;
                Set<String> resolving = new HashSet<>();
                while (value(version).matches("\\$\\{[^}]+}") && resolving.add(value(version))) {
                    String property = value(version);
                    version = child(properties, property.substring(2, property.length() - 1));
                }
                String current = value(version);
                if (!EXACT.matcher(current).matches()) continue;
                String tag = Pattern.quote(version.getTagName());
                var matches = Pattern.compile("<" + tag + "\\s*>\\s*(" + Pattern.quote(current)
                        + ")\\s*</" + tag + "\\s*>").matcher(masked);
                // Locate this occurrence, including repeated versions in a compact POM.
                var peers = document.getElementsByTagName(version.getTagName());
                int ordinal = 0;
                for (int j = 0; j < peers.getLength() && peers.item(j) != version; j++) {
                    if (current.equals(value((Element) peers.item(j)))) ordinal++;
                }
                while (matches.find()) {
                    if (ordinal-- != 0) continue;
                    String snippet = xml.substring(matches.start(), matches.end());
                    if (snippet.length() > 1024) break;
                    String after = xml.substring(matches.start(), matches.start(1)) + target
                            + xml.substring(matches.end(1), matches.end());
                    result.add(new Dependency(mavenName(group, artifact), "Maven", group + ":" + artifact,
                            current, path, line(xml, matches.start()), snippet, after));
                    break;
                }
            }
        }
        return result;
    }

    private String line(String text, int offset) {
        return "L" + (1 + text.substring(0, offset).chars().filter(ch -> ch == '\n').count());
    }

    private List<Dependency> npm(String path, String json, String target) throws IOException {
        JsonNode root = mapper.readTree(json);
        if (root == null || !root.isObject()) throw new IOException();
        boolean lock = path.endsWith("package-lock.json");
        List<Dependency> result = new ArrayList<>();
        try (var parser = mapper.getFactory().createParser(json)) {
            while (parser.nextToken() != null) {
                if (parser.currentToken() != JsonToken.FIELD_NAME) continue;
                String key = parser.currentName();
                String parent = parser.getParsingContext().getParent().getCurrentName();
                int start = (int) parser.currentTokenLocation().getCharOffset();
                int number = parser.currentTokenLocation().getLineNr();
                String packageName;
                if (!lock && parent != null && GROUPS.contains(parent)
                        && parser.getParsingContext().getParent().getParent().inRoot()) {
                    packageName = key;
                } else if (lock && "version".equals(key) && parent != null) {
                    var section = parser.getParsingContext().getParent().getParent();
                    if (section == null) continue;
                    if ("packages".equals(section.getCurrentName()) && parent.contains("node_modules/")) {
                        packageName = parent.substring(parent.lastIndexOf("node_modules/") + 13);
                    } else if (!root.has("packages") && "dependencies".equals(section.getCurrentName())) {
                        packageName = parent;
                    } else continue;
                } else continue;
                if (parser.nextToken() != JsonToken.VALUE_STRING) continue;
                String current = parser.getText();
                if (!EXACT.matcher(current).matches()) continue;
                int end = (int) parser.currentLocation().getCharOffset();
                String snippet = json.substring(start, end);
                if (snippet.length() > 1024 || !snippet.endsWith("\"" + current + "\"")) continue;
                String after = snippet.substring(0, snippet.length() - 1 - current.length()) + target + "\"";
                result.add(new Dependency(packageName, "npm", packageName, current, path, "L" + number, snippet, after));
            }
        }
        return result;
    }

    private List<Dependency> docker(String path, String source, String target) {
        List<Dependency> result = new ArrayList<>();
        var match = FROM.matcher(source);
        while (match.find()) {
            String image = match.group(1);
            String name = image.substring(image.lastIndexOf('/') + 1);
            String tag = match.group(2);
            if (!EXACT.matcher(tag).matches()) continue;
            int start = match.start(1);
            String snippet = source.substring(start, match.end());
            result.add(new Dependency(canonical(name), "Docker", image, tag, path, line(source, start),
                    snippet, image + ":" + target));
        }
        return result;
    }
}
