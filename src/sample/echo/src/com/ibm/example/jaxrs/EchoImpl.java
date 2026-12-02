package com.ibm.example.jaxrs;

import javax.xml.rpc.ServiceException;
import javax.xml.rpc.server.ServiceLifecycle;
import javax.xml.rpc.server.ServletEndpointContext;
import javax.xml.soap.SOAPException;
import javax.xml.soap.SOAPFactory;

public final class EchoImpl implements Echo, ServiceLifecycle {
    @Override
    public void init(Object context) throws ServiceException {
        ServletEndpointContext endpoint = (ServletEndpointContext) context;
        if (endpoint.getServletContext() == null) {
            throw new ServiceException("Missing Servlet context");
        }
        try {
            SOAPFactory.newInstance().createElement("echo");
        } catch (SOAPException failure) {
            throw new ServiceException("Application SOAP factory could not create an element", failure);
        }
    }

    @Override
    public String echo(String text) {
        return "echo: " + text;
    }

    @Override
    public void destroy() {
    }
}
