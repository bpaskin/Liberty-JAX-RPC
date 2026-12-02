package com.ibm.jaxrpc.jsr109;

import com.ibm.wsspi.adaptable.module.Container;
import com.ibm.wsspi.adaptable.module.adapters.ContainerAdapter;
import com.ibm.wsspi.artifact.ArtifactContainer;
import com.ibm.wsspi.artifact.ArtifactEntry;
import com.ibm.wsspi.artifact.factory.ArtifactContainerFactory;
import com.ibm.wsspi.artifact.overlay.OverlayContainer;
import com.ibm.wsspi.webcontainer.collaborator.WebAppInitializationCollaborator;
import com.ibm.wsspi.webcontainer.servlet.IServletConfig;
import com.ibm.wsspi.webcontainer.webapp.WebAppConfig;
import java.io.IOException;
import java.io.InputStream;
import java.io.OutputStream;
import java.nio.file.Files;
import java.nio.file.Path;
import java.nio.file.Paths;
import java.security.MessageDigest;
import java.util.ArrayList;
import java.util.Base64;
import java.util.Comparator;
import java.util.Iterator;
import java.util.List;
import java.util.Properties;
import java.util.logging.Level;
import java.util.logging.Logger;
import java.util.stream.Stream;
import java.util.zip.ZipEntry;
import java.util.zip.ZipFile;
import javax.xml.XMLConstants;
import javax.xml.parsers.DocumentBuilderFactory;
import org.w3c.dom.Element;
import org.w3c.dom.NodeList;

/** Binds JSR-109 servlet endpoints before Liberty initializes the web application. */
public final class WarDeployment implements WebAppInitializationCollaborator, ContainerAdapter<WarDeployment.Module> {
    private static final Logger LOG = Logger.getLogger(WarDeployment.class.getName());
    private static final String WEB_SERVICES = "WEB-INF/webservices.xml";
    private static final String RUNTIME = "WEB-INF/jaxrpc-ri-runtime.xml";
    private static final String RECORD = "WEB-INF/liberty-jaxrpc/deployment.properties";
    private static final String RI_LISTENER = "com.sun.xml.rpc.server.http.JAXRPCContextListener";
    private static final String RI_SERVLET = "com.sun.xml.rpc.server.http.JAXRPCServlet";

    private volatile ArtifactContainerFactory artifactFactory;

    public void bindArtifactFactory(ArtifactContainerFactory factory) {
        artifactFactory = factory;
    }

    @Override
    public Module adapt(Container module, OverlayContainer overlay, ArtifactContainer artifact, Container root) {
        return new Module(overlay, artifact);
    }

    @Override
    public void starting(Container module) {
        try {
            if (module.getEntry(WEB_SERVICES) == null && module.getEntry(RECORD) == null) {
                return;
            }
            Module access = module.adapt(Module.class);
            Path war = Paths.get(module.getPhysicalPath()).toAbsolutePath();
            if (!Files.isRegularFile(war) || !access.standalone) {
                ArtifactEntry descriptor = access.overlay.getEntry(access.base + WEB_SERVICES);
                if (descriptor != null) {
                    try (InputStream stream = descriptor.getInputStream()) {
                        if (!servletLinks(stream).isEmpty()) {
                            throw new IOException("Deploy servlet-based JSR-109 endpoints as a standalone WAR file");
                        }
                    }
                }
                return;
            }

            Properties previous;
            List<String> links;
            try (ZipFile source = new ZipFile(war.toFile())) {
                // A refreshed module can already include the overlay. Inspect the
                // physical archive to distinguish generated and original entries.
                previous = source.getEntry(RECORD) == null ? access.readRecord() : new Properties();
                ZipEntry descriptor = source.getEntry(WEB_SERVICES);
                if (descriptor == null || source.getEntry(RUNTIME) != null) {
                    access.remove(previous);
                    return;
                }
                try (InputStream stream = source.getInputStream(descriptor)) {
                    links = servletLinks(stream);
                }
            }
            if (links.isEmpty()) {
                access.remove(previous);
                return;
            }
            if (module.getEntry("WEB-INF/classes") == null) {
                throw new IOException("The WAR must include a WEB-INF/classes directory for generated JAX-RPC ties");
            }
            WebAppConfig config = module.adapt(WebAppConfig.class);
            List<IServletConfig> servlets = new ArrayList<>();
            for (String link : links) {
                IServletConfig servlet = config.getServletInfo(link);
                if (servlet == null) {
                    throw new IOException("No web.xml declaration for JSR-109 servlet-link " + link);
                }
                servlets.add(servlet);
            }

            String fingerprint = fingerprint(war);
            if (!fingerprint.equals(previous.getProperty("fingerprint")) || !access.cachedEntriesExist(previous)) {
                generate(access, war, previous, fingerprint);
                LOG.info("Prepared JSR-109 endpoints for " + war.getFileName());
            }
            for (IServletConfig servlet : servlets) {
                servlet.setClassName(RI_SERVLET);
            }
            if (!config.getListeners().contains(RI_LISTENER)) {
                config.addListener(RI_LISTENER);
            }
        } catch (Exception failure) {
            if (failure instanceof InterruptedException) {
                Thread.currentThread().interrupt();
            }
            LOG.log(Level.SEVERE, "Could not deploy JSR-109 endpoints for " + module.getPhysicalPath(), failure);
        }
    }

    @Override
    public void started(Container module) {
    }

    @Override
    public void stopping(Container module) {
    }

    @Override
    public void stopped(Container module) {
    }

    private void generate(Module module, Path war, Properties previous, String fingerprint) throws Exception {
        Path work = Files.createTempDirectory("liberty-jsr109-");
        try {
            // Complete generation before changing the overlay or servlet registrations.
            Path output = work.resolve("prepared.war");
            BindingCompiler.compile(war, output, work);
            if (!fingerprint.equals(fingerprint(war))) {
                throw new IOException("The WAR changed during JSR-109 deployment");
            }
            ArtifactContainer prepared = artifactFactory.getContainer(output.toFile(), output.toFile());
            if (prepared == null) {
                throw new IOException("Liberty could not open the generated JSR-109 archive");
            }

            List<String> paths = new ArrayList<>();
            try (ZipFile source = new ZipFile(war.toFile()); ZipFile zip = new ZipFile(output.toFile())) {
                Iterator<? extends ZipEntry> files = zip.stream().iterator();
                while (files.hasNext()) {
                    String path = files.next().getName();
                    if (generated(path) && source.getEntry(path) == null) {
                        paths.add(path);
                    }
                }
            }
            if (!paths.contains(RUNTIME)) {
                throw new IOException("The generated JSR-109 archive is missing " + RUNTIME);
            }

            Properties record = new Properties();
            record.setProperty("fingerprint", fingerprint);
            for (String path : paths) {
                record.setProperty("entry." + path, "");
            }
            try (OutputStream stream = Files.newOutputStream(work.resolve("deployment.properties"))) {
                record.store(stream, "Generated by the Liberty JSR-109 feature");
            }
            ArtifactContainer workContainer = artifactFactory.getContainer(work.toFile(), work.toFile());
            module.remove(previous);
            try {
                for (String path : paths) {
                    module.add(prepared.getEntry(path), path);
                }
                module.add(workContainer.getEntry("deployment.properties"), RECORD);
            } catch (IOException | RuntimeException failure) {
                module.remove(record);
                throw failure;
            }
        } finally {
            try (Stream<Path> entries = Files.walk(work)) {
                Iterator<Path> sorted = entries.sorted(Comparator.reverseOrder()).iterator();
                while (sorted.hasNext()) {
                    Files.delete(sorted.next());
                }
            } catch (IOException failure) {
                LOG.log(Level.WARNING, "Could not clean the JSR-109 compiler directory " + work, failure);
            }
        }
    }

    private static List<String> servletLinks(InputStream descriptor) throws Exception {
        DocumentBuilderFactory xml = DocumentBuilderFactory.newInstance();
        xml.setNamespaceAware(true);
        xml.setFeature(XMLConstants.FEATURE_SECURE_PROCESSING, true);
        xml.setFeature("http://apache.org/xml/features/disallow-doctype-decl", true);
        xml.setAttribute(XMLConstants.ACCESS_EXTERNAL_DTD, "");
        xml.setAttribute(XMLConstants.ACCESS_EXTERNAL_SCHEMA, "");
        Element root = xml.newDocumentBuilder().parse(descriptor).getDocumentElement();
        List<String> links = new ArrayList<>();
        if (root.getElementsByTagNameNS("*", "jaxrpc-mapping-file").getLength() != 0) {
            NodeList entries = root.getElementsByTagNameNS("*", "servlet-link");
            for (int index = 0; index < entries.getLength(); index++) {
                links.add(entries.item(index).getTextContent().trim());
            }
            if (links.isEmpty()) {
                throw new IOException("No servlet-link in the JAX-RPC webservices.xml");
            }
        }
        return links;
    }

    private static String fingerprint(Path war) throws Exception {
        MessageDigest digest = MessageDigest.getInstance("SHA-256");
        try (InputStream stream = Files.newInputStream(war)) {
            byte[] buffer = new byte[8192];
            int length;
            while ((length = stream.read(buffer)) != -1) {
                digest.update(buffer, 0, length);
            }
        }
        return BindingCompiler.runtimeVersion() + "/" + Base64.getEncoder().encodeToString(digest.digest());
    }

    private static boolean generated(String path) {
        return RUNTIME.equals(path) || path.matches("WEB-INF/liberty-jaxrpc/service-[0-9]+[.]xml[.]gz")
                || (path.startsWith("WEB-INF/classes/") && path.endsWith(".class"));
    }

    public static final class Module {
        private final OverlayContainer overlay;
        private final boolean standalone;
        private final String base;

        private Module(OverlayContainer overlay, ArtifactContainer original) {
            this.overlay = overlay;
            standalone = original.isRoot();
            base = original.getPath().endsWith("/") ? original.getPath() : original.getPath() + "/";
        }

        private boolean cachedEntriesExist(Properties record) {
            return overlay.getEntry(base + RUNTIME) != null && record.stringPropertyNames().stream()
                    .filter(key -> key.startsWith("entry."))
                    .allMatch(key -> overlay.getEntry(base + key.substring("entry.".length())) != null);
        }

        private Properties readRecord() throws IOException {
            Properties record = new Properties();
            ArtifactEntry entry = overlay.getEntry(base + RECORD);
            if (entry != null) {
                try (InputStream input = entry.getInputStream()) {
                    record.load(input);
                }
            }
            return record;
        }

        private void add(ArtifactEntry source, String path) throws IOException {
            if (source == null || !overlay.addToOverlay(source, base + path, true)) {
                throw new IOException("Could not add generated entry to the Liberty application overlay: " + path);
            }
        }

        private void remove(Properties record) {
            for (String key : record.stringPropertyNames()) {
                if (key.startsWith("entry.")) {
                    String path = key.substring("entry.".length());
                    if (generated(path) && !path.contains("..")) {
                        overlay.removeFromOverlay(base + path);
                    }
                }
            }
            if (record.containsKey("fingerprint")) {
                overlay.removeFromOverlay(base + RECORD);
            }
        }
    }
}
