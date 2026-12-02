package com.ibm.jaxrpc.build.jsr109;

import com.sun.xml.rpc.processor.modeler.j2ee.JaxRpcMappingXml;
import java.io.IOException;
import java.nio.file.Path;
import javax.xml.parsers.DocumentBuilder;
import javax.xml.parsers.DocumentBuilderFactory;
import javax.xml.parsers.ParserConfigurationException;

/** Supplies the namespace-aware DOM required by the RI's mapping model. */
public final class MappingDocumentBuilderFactory extends DocumentBuilderFactory {
    private static final String PROPERTY = "javax.xml.parsers.DocumentBuilderFactory";
    private static DocumentBuilderFactory platformFactory;

    static synchronized JaxRpcMappingXml load(Path mapping) throws IOException {
        String previous = System.getProperty(PROPERTY);
        platformFactory = DocumentBuilderFactory.newInstance();
        System.setProperty(PROPERTY, MappingDocumentBuilderFactory.class.getName());
        try {
            return new JaxRpcMappingXml(mapping.toUri().toASCIIString());
        } finally {
            if (previous == null) {
                System.clearProperty(PROPERTY);
            } else {
                System.setProperty(PROPERTY, previous);
            }
            platformFactory = null;
        }
    }

    @Override
    public DocumentBuilder newDocumentBuilder() throws ParserConfigurationException {
        return Descriptors.builder(platformFactory);
    }

    @Override
    public void setFeature(String name, boolean value) throws ParserConfigurationException {
        // The RI requests validation against external schemas. Keep parsing offline.
        if (!name.equals("http://xml.org/sax/features/validation")
                && !name.startsWith("http://apache.org/xml/features/validation/")) {
            platformFactory.setFeature(name, value);
        }
    }

    @Override
    public boolean getFeature(String name) throws ParserConfigurationException {
        return platformFactory.getFeature(name);
    }

    @Override
    public void setAttribute(String name, Object value) {
        platformFactory.setAttribute(name, value);
    }

    @Override
    public Object getAttribute(String name) {
        return platformFactory.getAttribute(name);
    }
}
