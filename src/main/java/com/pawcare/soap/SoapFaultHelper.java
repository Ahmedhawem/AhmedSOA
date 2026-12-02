package com.pawcare.soap;

import jakarta.xml.soap.SOAPConstants;
import jakarta.xml.soap.SOAPException;
import jakarta.xml.soap.SOAPFactory;
import jakarta.xml.soap.SOAPFault;
import jakarta.xml.ws.soap.SOAPFaultException;

import javax.xml.namespace.QName;

/**
 * Utilitaire de construction de SOAPFault métier normalisés sans exposer de détails internes.
 */
public final class SoapFaultHelper {

    private SoapFaultHelper() {
    }

    public static SOAPFaultException clientFault(String message) {
        return createFault("Client", message);
    }

    public static SOAPFaultException unauthorizedFault(String message) {
        return createFault("Client", message);
    }

    public static SOAPFaultException forbiddenFault(String message) {
        return createFault("Client", message);
    }

    public static SOAPFaultException serverFault(String message) {
        return createFault("Server", message);
    }

    private static SOAPFaultException createFault(String faultCodeLocalName, String message) {
        String safeMessage = (message == null || message.isBlank())
                ? "Erreur lors du traitement SOAP."
                : message;
        try {
            SOAPFactory factory = SOAPFactory.newInstance(SOAPConstants.SOAP_1_1_PROTOCOL);
            QName faultCode = new QName(SOAPConstants.URI_NS_SOAP_1_1_ENVELOPE, faultCodeLocalName);
            SOAPFault fault = factory.createFault(safeMessage, faultCode);
            return new SOAPFaultException(fault);
        } catch (SOAPException ex) {
            throw new IllegalStateException("Impossible de construire le SOAPFault.", ex);
        }
    }
}
