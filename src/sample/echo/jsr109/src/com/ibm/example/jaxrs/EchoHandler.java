package com.ibm.example.jaxrs;

import javax.xml.namespace.QName;
import javax.xml.rpc.JAXRPCException;
import javax.xml.rpc.handler.GenericHandler;
import javax.xml.rpc.handler.HandlerInfo;
import javax.xml.rpc.handler.MessageContext;
import javax.xml.rpc.handler.soap.SOAPMessageContext;
import javax.xml.soap.SOAPEnvelope;
import javax.xml.soap.SOAPException;
import javax.xml.soap.SOAPHeader;

public final class EchoHandler extends GenericHandler {
    private static final QName HEADER = new QName("urn:liberty-jaxrpc:handler", "converted", "jsr109");
    private String value;

    @Override
    public void init(HandlerInfo info) {
        value = (String) info.getHandlerConfig().get("value");
    }

    @Override
    public QName[] getHeaders() {
        return new QName[0];
    }

    @Override
    public boolean handleResponse(MessageContext context) {
        try {
            SOAPEnvelope envelope = ((SOAPMessageContext) context).getMessage().getSOAPPart().getEnvelope();
            SOAPHeader header = envelope.getHeader();
            if (header == null) {
                header = envelope.addHeader();
            }
            header.addHeaderElement(HEADER).addTextNode(value);
            return true;
        } catch (SOAPException failure) {
            throw new JAXRPCException(failure);
        }
    }
}
