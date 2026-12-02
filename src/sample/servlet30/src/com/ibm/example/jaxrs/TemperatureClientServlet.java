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

public final class TemperatureClientServlet extends HttpServlet {
    private static final String NAMESPACE = "urn:liberty-jaxrpc:temperature";

    @Override
    protected void doGet(HttpServletRequest request, HttpServletResponse response)
            throws ServletException, IOException {
        String address = "http://127.0.0.1:" + request.getLocalPort()
                + request.getContextPath() + "/temperature";
        try {
            Service service = ServiceFactory.newInstance().createService(
                    URI.create(address + "?WSDL").toURL(), new QName(NAMESPACE, "TemperatureService"));
            Call call = service.createCall(new QName(NAMESPACE, "TemperaturePort"), new QName(NAMESPACE, "toFahrenheit"));
            call.setTargetEndpointAddress(address);

            double result = (Double) call.invoke(new Object[]{20.0});
            response.setContentType("text/plain;charset=UTF-8");
            response.getWriter().println(result);
        } catch (Exception failure) {
            throw new ServletException("Temperature SOAP call failed", failure);
        }
    }
}
