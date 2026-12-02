package com.ibm.jaxrpc;

import com.sun.xml.messaging.saaj.soap.ver1_1.SOAPFactory1_1Impl;
import com.sun.xml.messaging.saaj.soap.ver1_1.SOAPMessageFactory1_1Impl;
import javax.xml.soap.MessageFactory;
import javax.xml.soap.SOAPFactory;

/**
 * Selects the SAAJ implementation packaged with JAX-RPC. The RI uses
 * implementation-specific SAAJ methods that require this provider.
 */
public final class SoapFactories {
    private SoapFactories() {
    }

    public static MessageFactory newMessageFactory() {
        return new SOAPMessageFactory1_1Impl();
    }

    public static SOAPFactory newSoapFactory() {
        return new SOAPFactory1_1Impl();
    }
}
