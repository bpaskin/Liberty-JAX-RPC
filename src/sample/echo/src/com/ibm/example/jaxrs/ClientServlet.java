package com.ibm.example.jaxrs;

import java.io.IOException;
import java.net.URI;
import javax.servlet.ServletException;
import javax.servlet.http.HttpServlet;
import javax.servlet.http.HttpServletRequest;
import javax.servlet.http.HttpServletResponse;
import javax.xml.namespace.QName;
import javax.xml.rpc.Call;
import javax.xml.rpc.Service;
import javax.xml.rpc.ServiceFactory;

public final class ClientServlet extends HttpServlet {
    @Override
    protected void doGet(HttpServletRequest request, HttpServletResponse response)
            throws ServletException, IOException {
        String address = "http://127.0.0.1:" + request.getLocalPort()
                + request.getContextPath() + "/echo";
        try {
            String namespace = "urn:liberty-jaxrpc:wsdlEcho";
            Service service = ServiceFactory.newInstance().createService(
                    URI.create(address + "?WSDL").toURL(), new QName(namespace, "Echo"));
            String operation = getServletConfig().getInitParameter("operation");
            Call call = service.createCall(new QName(namespace, "EchoPort"),
                    new QName(namespace, operation == null ? "echo" : operation));
            call.setTargetEndpointAddress(address);
            String result = (String) call.invoke(new Object[]{"Liberty"});
            response.setContentType("text/plain;charset=UTF-8");
            response.getWriter().println(result);
        } catch (Exception failure) {
            throw new ServletException("JAX-RPC invocation failed", failure);
        }
    }
}
