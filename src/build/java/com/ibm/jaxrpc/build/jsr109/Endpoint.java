package com.ibm.jaxrpc.build.jsr109;

import com.sun.xml.rpc.processor.config.HandlerChainInfo;
import javax.xml.namespace.QName;

final class Endpoint {
    final String name;
    final String serviceInterface;
    final String implementation;
    final String url;
    final QName service;
    final QName port;
    final HandlerChainInfo handlers;
    QName resolvedService;
    String tie;

    Endpoint(String name, String serviceInterface, String implementation, String url,
             QName service, QName port, HandlerChainInfo handlers) {
        this.name = name;
        this.serviceInterface = serviceInterface;
        this.implementation = implementation;
        this.url = url;
        this.service = service;
        this.port = port;
        this.handlers = handlers;
    }

    boolean matches(QName serviceName, QName portName) {
        return port.equals(portName) && (service == null || service.equals(serviceName));
    }
}
