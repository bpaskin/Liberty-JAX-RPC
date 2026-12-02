package com.ibm.jaxrpc.build.jsr109;

import java.io.IOException;
import java.nio.file.Path;
import java.util.ArrayList;
import java.util.List;
import javax.xml.XMLConstants;
import javax.xml.namespace.QName;
import javax.xml.parsers.DocumentBuilder;
import javax.xml.parsers.DocumentBuilderFactory;
import javax.xml.parsers.ParserConfigurationException;
import javax.xml.transform.OutputKeys;
import javax.xml.transform.Transformer;
import javax.xml.transform.TransformerFactory;
import javax.xml.transform.dom.DOMSource;
import javax.xml.transform.stream.StreamResult;
import org.w3c.dom.Document;
import org.w3c.dom.Element;
import org.w3c.dom.Node;
import org.xml.sax.SAXException;

final class Descriptors {
    private Descriptors() {
    }

    static DocumentBuilder builder(DocumentBuilderFactory factory) throws ParserConfigurationException {
        factory.setNamespaceAware(true);
        factory.setXIncludeAware(false);
        factory.setFeature(XMLConstants.FEATURE_SECURE_PROCESSING, true);
        factory.setFeature("http://apache.org/xml/features/disallow-doctype-decl", true);
        factory.setAttribute(XMLConstants.ACCESS_EXTERNAL_DTD, "");
        factory.setAttribute(XMLConstants.ACCESS_EXTERNAL_SCHEMA, "");
        return factory.newDocumentBuilder();
    }

    static Element read(Path file) throws IOException {
        try {
            return builder(DocumentBuilderFactory.newInstance()).parse(file.toFile()).getDocumentElement();
        } catch (ParserConfigurationException | SAXException failure) {
            throw new IOException("Cannot read " + file.getFileName() + ": " + failure.getMessage(), failure);
        }
    }

    static Document create(String namespace, String name) throws ParserConfigurationException {
        Document document = builder(DocumentBuilderFactory.newInstance()).newDocument();
        document.appendChild(document.createElementNS(namespace, name));
        return document;
    }

    static void write(Document document, Path file) throws Exception {
        TransformerFactory factory = TransformerFactory.newInstance();
        factory.setFeature(XMLConstants.FEATURE_SECURE_PROCESSING, true);
        Transformer transformer = factory.newTransformer();
        transformer.setOutputProperty(OutputKeys.INDENT, "yes");
        transformer.transform(new DOMSource(document), new StreamResult(file.toFile()));
    }

    static List<Element> children(Element parent, String localName) {
        List<Element> elements = new ArrayList<>();
        for (Node node = parent.getFirstChild(); node != null; node = node.getNextSibling()) {
            if (node instanceof Element && localName.equals(node.getLocalName())) {
                elements.add((Element) node);
            }
        }
        return elements;
    }

    static Element required(Element parent, String name) throws IOException {
        return one(parent, name, true);
    }

    static String value(Element parent, String name) throws IOException {
        String text = required(parent, name).getTextContent().trim();
        if (text.isEmpty()) {
            throw new IOException("Missing value for <" + name + ">");
        }
        return text;
    }

    static QName qname(Element parent, String name, boolean required) throws IOException {
        Element element = one(parent, name, required);
        return element == null ? null : qname(element);
    }

    static QName qname(Element element) throws IOException {
        String text = element.getTextContent().trim();
        int separator = text.indexOf(':');
        String prefix = separator < 0 ? null : text.substring(0, separator);
        String namespace = element.lookupNamespaceURI(prefix);
        String localName = text.substring(separator + 1);
        if (localName.isEmpty() || localName.indexOf(':') != -1 || (prefix != null && namespace == null)) {
            throw new IOException("Invalid QName in <" + element.getLocalName() + ">: " + text);
        }
        return new QName(namespace, localName);
    }

    private static Element one(Element parent, String name, boolean required) throws IOException {
        List<Element> elements = children(parent, name);
        if (elements.isEmpty() && !required) {
            return null;
        }
        if (elements.size() != 1) {
            throw new IOException("Expected one <" + name + "> in <" + parent.getLocalName() + ">");
        }
        return elements.get(0);
    }
}
