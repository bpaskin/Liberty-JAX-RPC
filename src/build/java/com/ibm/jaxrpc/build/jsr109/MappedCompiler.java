package com.ibm.jaxrpc.build.jsr109;

import com.sun.xml.rpc.processor.config.Configuration;
import com.sun.xml.rpc.processor.config.J2EEModelInfo;
import com.sun.xml.rpc.processor.model.Model;
import com.sun.xml.rpc.processor.model.ModelProperties;
import com.sun.xml.rpc.processor.model.Port;
import com.sun.xml.rpc.processor.model.Service;
import com.sun.xml.rpc.tools.wscompile.CompileTool;
import java.io.ByteArrayOutputStream;
import java.io.IOException;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.ArrayList;
import java.util.List;
import javax.xml.namespace.QName;

final class MappedCompiler extends CompileTool {
    private final Path wsdl;
    private final Path mapping;
    private final List<Endpoint> endpoints;
    private final int descriptionNumber;

    private MappedCompiler(ByteArrayOutputStream log, Path wsdl, Path mapping,
                           List<Endpoint> endpoints, int descriptionNumber) {
        super(log, "JSR-109 code generation");
        this.wsdl = wsdl;
        this.mapping = mapping;
        this.endpoints = endpoints;
        this.descriptionNumber = descriptionNumber;
    }

    static void generate(Path wsdl, Path mapping, List<Endpoint> endpoints, int number,
                         String classpath, Path generated, Path model) throws IOException {
        Files.createDirectories(generated);
        ByteArrayOutputStream log = new ByteArrayOutputStream();
        MappedCompiler tool = new MappedCompiler(log, wsdl, mapping, endpoints, number);
        // The wscompile argument parser requires a file argument. createConfiguration uses the mapping.
        if (!tool.run(new String[]{
                "-gen:server", "-f:donotoverride,infix:LibertyJsr109" + number,
                "-classpath", classpath, "-d", generated.toString(), "-nd", generated.toString(),
                "-model", model.toString(), mapping.toString()
        }) || !tool.wasSuccessful()) {
            throw new IOException("JAX-RPC code generation failed for " + wsdl.getFileName() + "\n" + log);
        }
        if (!Files.isRegularFile(model)) {
            throw new IOException("The RI did not generate a model for " + wsdl.getFileName());
        }
        for (Endpoint endpoint : endpoints) {
            Path tie = generated.resolve(endpoint.tie.replace('.', '/') + ".class");
            if (!Files.isRegularFile(tie)) {
                throw new IOException("The RI did not generate a server tie for " + endpoint.port);
            }
        }
    }

    @Override
    protected Configuration createConfiguration() throws IOException {
        J2EEModelInfo info = new J2EEModelInfo(MappingDocumentBuilderFactory.load(mapping));
        info.setLocation(wsdl.toUri().toASCIIString());
        Configuration configuration = new Configuration(getEnvironment());
        configuration.setModelInfo(info);
        return configuration;
    }

    @Override
    protected void withModelHook() {
        Model model = (Model) getProcessor().getModel();
        if (model == null) {
            throw new IllegalArgumentException("The RI could not model " + wsdl.getFileName());
        }
        List<Service> services = new ArrayList<>();
        for (Object value : model.getServicesList()) {
            Service service = (Service) value;
            List<Port> ports = new ArrayList<>();
            for (Object entry : service.getPortsList()) {
                Port port = (Port) entry;
                QName portName = (QName) port.getProperty(ModelProperties.PROPERTY_WSDL_PORT_NAME);
                if (portName == null) {
                    portName = port.getName();
                }
                Endpoint endpoint = findEndpoint(service.getName(), portName);
                if (endpoint != null) {
                    configurePort(endpoint, service, port);
                    ports.add(port);
                }
            }
            if (!ports.isEmpty()) {
                service.setPortsList(ports);
                services.add(service);
            }
        }
        for (Endpoint endpoint : endpoints) {
            if (endpoint.tie == null) {
                throw new IllegalArgumentException("WSDL port not found for " + endpoint.name + ": " + endpoint.port);
            }
        }
        model.setServicesList(services);
    }

    private Endpoint findEndpoint(QName service, QName port) {
        Endpoint selected = null;
        for (Endpoint endpoint : endpoints) {
            if (endpoint.matches(service, port)) {
                if (selected != null || endpoint.tie != null) {
                    throw new IllegalArgumentException("Ambiguous WSDL service/port " + service + " / " + port);
                }
                selected = endpoint;
            }
        }
        return selected;
    }

    private void configurePort(Endpoint endpoint, Service service, Port port) {
        if (!endpoint.serviceInterface.equals(port.getJavaInterface().getName())) {
            throw new IllegalArgumentException("The mapping for " + endpoint.port + " resolves to "
                    + port.getJavaInterface().getName() + ", expected " + endpoint.serviceInterface);
        }
        port.getJavaInterface().setImpl(endpoint.implementation);
        port.setServerHandlerChainInfo(endpoint.handlers);
        endpoint.tie = endpoint.serviceInterface + "_LibertyJsr109" + descriptionNumber
                + "_" + (endpoints.indexOf(endpoint) + 1) + "_Tie";
        port.setProperty(ModelProperties.PROPERTY_TIE_CLASS_NAME, endpoint.tie);
        endpoint.resolvedService = service.getName();
    }
}
