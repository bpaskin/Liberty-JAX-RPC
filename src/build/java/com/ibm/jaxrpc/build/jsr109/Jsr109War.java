package com.ibm.jaxrpc.build.jsr109;

import static com.ibm.jaxrpc.build.jsr109.Descriptors.children;
import static com.ibm.jaxrpc.build.jsr109.Descriptors.qname;
import static com.ibm.jaxrpc.build.jsr109.Descriptors.required;
import static com.ibm.jaxrpc.build.jsr109.Descriptors.value;

import com.sun.xml.rpc.processor.config.HandlerChainInfo;
import com.sun.xml.rpc.processor.config.HandlerInfo;
import java.io.File;
import java.io.IOException;
import java.net.URI;
import java.nio.file.Files;
import java.nio.file.Path;
import java.nio.file.Paths;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.HashMap;
import java.util.HashSet;
import java.util.Iterator;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.stream.Stream;
import javax.xml.XMLConstants;
import org.w3c.dom.Document;
import org.w3c.dom.Element;
import org.w3c.dom.NodeList;

/** Converts a servlet-based JSR-109 WAR into an RI WAR for the Liberty feature. */
public final class Jsr109War {
    private static final String WEB_XML = "WEB-INF/web.xml";
    private static final String WEBSERVICES_XML = "WEB-INF/webservices.xml";
    private static final String RUNTIME_XML = "WEB-INF/jaxrpc-ri-runtime.xml";
    private static final String RUNTIME_NS = "http://java.sun.com/xml/ns/jax-rpc/ri/runtime";
    private static final String WSDL_NS = "http://schemas.xmlsoap.org/wsdl/";
    private static final String RI_LISTENER = "com.sun.xml.rpc.server.http.JAXRPCContextListener";
    private static final String RI_SERVLET = "com.sun.xml.rpc.server.http.JAXRPCServlet";

    private final Path war;
    private final Path workspace;
    private final Element web;
    private final Map<String, Element> servletClasses = new HashMap<>();
    private final Set<String> endpointNames = new HashSet<>();
    private final Set<String> endpointUrls = new HashSet<>();

    private Jsr109War(Path war, Path workspace) throws IOException {
        this.war = war;
        this.workspace = workspace;
        this.web = read(war.resolve(WEB_XML), "web-app");
        for (Element servlet : children(web, "servlet")) {
            String name = value(servlet, "servlet-name");
            List<Element> classes = children(servlet, "servlet-class");
            if (classes.size() == 1 && servletClasses.putIfAbsent(name, classes.get(0)) != null) {
                throw new IOException("Duplicate servlet declaration: " + name);
            }
        }
    }

    public static void main(String[] args) {
        if (args.length != 2) {
            System.err.println("Usage: " + Jsr109War.class.getName() + " INPUT_WAR OUTPUT_WAR");
            System.exit(2);
        }
        try {
            Path input = Paths.get(args[0]).toAbsolutePath().normalize();
            Path output = Paths.get(args[1]).toAbsolutePath().normalize();
            convert(input, output);
            System.out.println("Prepared JSR-109 WAR: " + output);
        } catch (Exception failure) {
            System.err.println(failure.getMessage());
            System.exit(1);
        }
    }

    private static void convert(Path input, Path output) throws Exception {
        if (input.equals(output) || (Files.exists(output) && Files.isSameFile(input, output))) {
            throw new IOException("Input and output WARs must be different files");
        }
        Path workspace = Files.createTempDirectory("liberty-jsr109-");
        try {
            Path war = Files.createDirectory(workspace.resolve("application"));
            WarFiles.extract(input, war);
            new Jsr109War(war, workspace).prepare();
            WarFiles.pack(war, output);
        } finally {
            WarFiles.deleteTree(workspace);
        }
    }

    private void prepare() throws Exception {
        if (Files.exists(war.resolve(RUNTIME_XML)) || Files.exists(war.resolve("WEB-INF/jaxrpc-ri.xml"))) {
            throw new IOException("The input WAR already declares Eclipse RI endpoints");
        }
        Element webservices = read(war.resolve(WEBSERVICES_XML), "webservices");
        List<Element> descriptions = children(webservices, "webservice-description");
        if (descriptions.isEmpty()) {
            throw new IOException("No webservice-description declarations in " + WEBSERVICES_XML);
        }
        Path classes = Files.createDirectories(war.resolve("WEB-INF/classes"));
        Path metadata = Files.createDirectories(war.resolve("WEB-INF/liberty-jaxrpc"));
        String classpath = applicationClasspath(classes);
        Document runtime = Descriptors.create(RUNTIME_NS, "endpoints");
        runtime.getDocumentElement().setAttribute("version", "1.0");
        int number = 0;
        for (Element description : descriptions) {
            Path wsdl = warResource(value(description, "wsdl-file"));
            Path mapping = warResource(value(description, "jaxrpc-mapping-file"));
            read(mapping, "java-wsdl-mapping");
            validateLocalImports(wsdl, read(wsdl, "definitions"), new HashSet<>());
            List<Endpoint> endpoints = readEndpoints(description);

            number++;
            Path model = metadata.resolve("service-" + number + ".xml.gz");
            Path generated = workspace.resolve("generated-" + number);
            MappedCompiler.generate(wsdl, mapping, endpoints, number, classpath, generated, model);
            mergeClasses(generated, classes);
            for (Endpoint endpoint : endpoints) {
                addRuntimeEndpoint(runtime, endpoint, model, wsdl);
            }
        }
        registerListener();
        Descriptors.write(web.getOwnerDocument(), war.resolve(WEB_XML));
        Descriptors.write(runtime, war.resolve(RUNTIME_XML));
        // Prevent Liberty's JAX-WS deployer from interpreting the converted JAX-RPC declarations.
        Files.move(war.resolve(WEBSERVICES_XML), metadata.resolve("webservices.xml"));
    }

    private List<Endpoint> readEndpoints(Element description) throws IOException {
        List<Endpoint> endpoints = new ArrayList<>();
        for (Element component : children(description, "port-component")) {
            String name = value(component, "port-component-name");
            Element bean = required(component, "service-impl-bean");
            if (!children(bean, "ejb-link").isEmpty()) {
                throw new IOException("EJB endpoint " + name + " requires container-managed JSR-109 deployment");
            }
            String servlet = value(bean, "servlet-link");
            Element servletClass = servletClasses.remove(servlet);
            if (servletClass == null) {
                throw new IOException("Expected a distinct servlet-class declaration for servlet-link " + servlet);
            }
            String url = servletUrl(servlet);
            if (!endpointNames.add(name) || !endpointUrls.add(url)) {
                throw new IOException("Duplicate endpoint name or URL: " + name + " " + url);
            }
            String implementation = servletClass.getTextContent().trim();
            if (implementation.isEmpty()) {
                throw new IOException("Missing implementation class for servlet " + servlet);
            }
            endpoints.add(new Endpoint(name, value(component, "service-endpoint-interface"), implementation,
                    url, qname(component, "wsdl-service", false), qname(component, "wsdl-port", true),
                    handlers(component)));
            servletClass.setTextContent(RI_SERVLET);
        }
        if (endpoints.isEmpty()) {
            throw new IOException("No port-component declarations in webservice-description");
        }
        return endpoints;
    }

    private String servletUrl(String servlet) throws IOException {
        List<Element> patterns = new ArrayList<>();
        for (Element mapping : children(web, "servlet-mapping")) {
            if (servlet.equals(value(mapping, "servlet-name"))) {
                patterns.addAll(children(mapping, "url-pattern"));
            }
        }
        String url = patterns.size() == 1 ? patterns.get(0).getTextContent().trim() : "";
        if (!url.startsWith("/") || url.equals("/") || url.contains("*")) {
            throw new IOException("Servlet " + servlet + " must have one exact URL mapping, such as /services/echo");
        }
        return url;
    }

    private static HandlerChainInfo handlers(Element component) throws IOException {
        if (!children(component, "handler-chains").isEmpty()) {
            throw new IOException("Use JAX-RPC <handler> declarations for " + value(component, "port-component-name"));
        }
        HandlerChainInfo chain = new HandlerChainInfo();
        for (Element handler : children(component, "handler")) {
            HandlerInfo info = new HandlerInfo();
            info.setHandlerClassName(value(handler, "handler-class"));
            Map<String, String> parameters = new HashMap<>();
            for (Element parameter : children(handler, "init-param")) {
                parameters.put(value(parameter, "param-name"), required(parameter, "param-value").getTextContent());
            }
            info.setProperties(parameters);
            for (Element header : children(handler, "soap-header")) {
                info.addHeaderName(qname(header));
            }
            for (Element role : children(handler, "soap-role")) {
                chain.addRole(role.getTextContent().trim());
            }
            chain.add(info);
        }
        return chain;
    }

    private void addRuntimeEndpoint(Document runtime, Endpoint endpoint, Path model, Path wsdl) {
        Element entry = runtime.createElementNS(RUNTIME_NS, "endpoint");
        entry.setAttribute("name", endpoint.name);
        entry.setAttribute("interface", endpoint.serviceInterface);
        entry.setAttribute("implementation", endpoint.implementation);
        entry.setAttribute("tie", endpoint.tie);
        entry.setAttribute("model", "/" + WarFiles.entryName(war, model));
        entry.setAttribute("wsdl", "/" + WarFiles.entryName(war, wsdl));
        entry.setAttribute("service", endpoint.resolvedService.toString());
        entry.setAttribute("port", endpoint.port.toString());
        entry.setAttribute("urlpattern", endpoint.url);
        runtime.getDocumentElement().appendChild(entry);
    }

    private void registerListener() throws IOException {
        for (Element listener : children(web, "listener")) {
            if (RI_LISTENER.equals(value(listener, "listener-class"))) {
                return;
            }
        }
        Document document = web.getOwnerDocument();
        String prefix = web.getPrefix() == null ? "" : web.getPrefix() + ":";
        Element listener = document.createElementNS(web.getNamespaceURI(), prefix + "listener");
        Element className = document.createElementNS(web.getNamespaceURI(), prefix + "listener-class");
        className.setTextContent(RI_LISTENER);
        listener.appendChild(className);
        web.insertBefore(listener, children(web, "servlet").get(0));
    }

    private String applicationClasspath(Path classes) throws IOException {
        StringBuilder classpath = new StringBuilder(classes.toString());
        Path lib = war.resolve("WEB-INF/lib");
        if (Files.isDirectory(lib)) {
            try (Stream<Path> paths = Files.list(lib)) {
                paths.filter(path -> Files.isRegularFile(path) && path.toString().endsWith(".jar"))
                        .sorted().forEach(path -> classpath.append(File.pathSeparator).append(path));
            }
        }
        return classpath.toString();
    }

    private static void mergeClasses(Path generated, Path classes) throws IOException {
        try (Stream<Path> paths = Files.walk(generated)) {
            Iterator<Path> entries = paths.filter(path -> path.toString().endsWith(".class")).iterator();
            while (entries.hasNext()) {
                Path file = entries.next();
                Path destination = classes.resolve(generated.relativize(file));
                if (!Files.exists(destination)) {
                    Files.createDirectories(destination.getParent());
                    Files.copy(file, destination);
                } else if (!Arrays.equals(Files.readAllBytes(file), Files.readAllBytes(destination))) {
                    throw new IOException("Conflicting generated class: " + WarFiles.entryName(generated, file));
                }
            }
        }
    }

    private Path warResource(String location) throws IOException {
        if (location.startsWith("/")) {
            location = location.substring(1);
        }
        Path path = war.resolve(location).normalize();
        if (!path.startsWith(war) || !Files.isRegularFile(path)) {
            throw new IOException("Missing WAR resource: " + location);
        }
        return path;
    }

    private void validateLocalImports(Path path, Element xml, Set<Path> seen) throws IOException {
        seen.add(path);
        NodeList elements = xml.getElementsByTagNameNS("*", "*");
        for (int index = 0; index < elements.getLength(); index++) {
            Element element = (Element) elements.item(index);
            String location = dependencyLocation(element);
            if (location.isEmpty()) {
                continue;
            }
            URI dependency = path.toUri().resolve(location);
            if (!"file".equals(dependency.getScheme()) || dependency.getAuthority() != null
                    || dependency.getFragment() != null || dependency.getQuery() != null) {
                throw new IOException("WSDL and schema imports must refer to WAR files: " + location);
            }
            Path imported = Paths.get(dependency).normalize();
            if (!imported.startsWith(war) || !Files.isRegularFile(imported)) {
                throw new IOException("Missing packaged WSDL or schema import: " + location);
            }
            if (!seen.contains(imported)) {
                validateLocalImports(imported, Descriptors.read(imported), seen);
            }
        }
    }

    private static String dependencyLocation(Element element) {
        String localName = element.getLocalName();
        if (WSDL_NS.equals(element.getNamespaceURI()) && "import".equals(localName)) {
            return element.getAttribute("location").trim();
        }
        if (XMLConstants.W3C_XML_SCHEMA_NS_URI.equals(element.getNamespaceURI())
                && ("import".equals(localName) || "include".equals(localName) || "redefine".equals(localName))) {
            return element.getAttribute("schemaLocation").trim();
        }
        return "";
    }

    private static Element read(Path path, String name) throws IOException {
        if (!Files.isRegularFile(path)) {
            throw new IOException("Missing " + path.getFileName());
        }
        Element root = Descriptors.read(path);
        if (!name.equals(root.getLocalName())) {
            throw new IOException("Expected <" + name + "> in " + path.getFileName());
        }
        return root;
    }
}
