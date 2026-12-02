package com.pawcare.service;

import com.pawcare.exception.CatalogException;
import com.pawcare.exception.SpeciesNotFoundException;
import com.pawcare.model.BreedInfo;
import com.pawcare.model.SpeciesInfo;
import com.pawcare.model.VaccineProtocolInfo;
import org.w3c.dom.Document;
import org.w3c.dom.Element;
import org.w3c.dom.NodeList;
import org.xml.sax.SAXException;

import javax.xml.XMLConstants;
import javax.xml.namespace.QName;
import javax.xml.parsers.DocumentBuilder;
import javax.xml.parsers.DocumentBuilderFactory;
import javax.xml.parsers.ParserConfigurationException;
import javax.xml.transform.dom.DOMSource;
import javax.xml.transform.stream.StreamSource;
import javax.xml.validation.Schema;
import javax.xml.validation.SchemaFactory;
import javax.xml.xpath.XPath;
import javax.xml.xpath.XPathConstants;
import javax.xml.xpath.XPathExpressionException;
import javax.xml.xpath.XPathFactory;
import java.io.IOException;
import java.io.InputStream;
import java.util.ArrayList;
import java.util.Collections;
import java.util.List;
import java.util.Map;
import java.util.Objects;
/**
 * Service d'accès au référentiel XML des espèces, races et protocoles vaccinaux.
 * Valide le document XML via XSD (SchemaFactory) puis exécute des requêtes XPath (XPathFactory).
 */
public class CatalogXmlService {

    public static final String DEFAULT_XML_RESOURCE = "pawcare-catalog.xml";
    public static final String DEFAULT_XSD_RESOURCE = "pawcare-catalog.xsd";

    private static volatile CatalogXmlService defaultInstance;

    private final Document catalogDocument;

    public CatalogXmlService() {
        this(DEFAULT_XML_RESOURCE, DEFAULT_XSD_RESOURCE);
    }

    public CatalogXmlService(String xmlResourcePath, String xsdResourcePath) {
        Objects.requireNonNull(xmlResourcePath, "xmlResourcePath ne doit pas être null");
        Objects.requireNonNull(xsdResourcePath, "xsdResourcePath ne doit pas être null");
        this.catalogDocument = loadAndValidate(xmlResourcePath, xsdResourcePath);
    }

    /**
     * Retourne l'instance par défaut mise en cache après chargement et validation XSD réussis.
     */
    public static CatalogXmlService getDefaultInstance() {
        CatalogXmlService current = defaultInstance;
        if (current != null) {
            return current;
        }
        synchronized (CatalogXmlService.class) {
            if (defaultInstance == null) {
                defaultInstance = new CatalogXmlService();
            }
            return defaultInstance;
        }
    }

    public List<SpeciesInfo> getAllSpecies() {
        NodeList nodes = evaluateNodeList("/catalog/species", Collections.emptyMap());
        List<SpeciesInfo> result = new ArrayList<>(nodes.getLength());
        for (int i = 0; i < nodes.getLength(); i++) {
            Element el = (Element) nodes.item(i);
            result.add(new SpeciesInfo(el.getAttribute("code"), el.getAttribute("name")));
        }
        return Collections.unmodifiableList(result);
    }

    public boolean speciesExists(String speciesCode) {
        if (speciesCode == null || speciesCode.isBlank()) {
            return false;
        }
        return evaluateBoolean(
                "boolean(/catalog/species[@code=$speciesCode])",
                Map.of("speciesCode", speciesCode));
    }

    public List<BreedInfo> getBreedsBySpecies(String speciesCode) {
        if (!speciesExists(speciesCode)) {
            throw new SpeciesNotFoundException(speciesCode);
        }
        NodeList nodes = evaluateNodeList(
                "/catalog/species[@code=$speciesCode]/breeds/breed",
                Map.of("speciesCode", speciesCode));
        List<BreedInfo> result = new ArrayList<>(nodes.getLength());
        for (int i = 0; i < nodes.getLength(); i++) {
            Element el = (Element) nodes.item(i);
            result.add(new BreedInfo(
                    el.getAttribute("code"),
                    el.getAttribute("name"),
                    el.getAttribute("sizeCategory")));
        }
        return Collections.unmodifiableList(result);
    }

    public boolean isValidSpeciesAndBreed(String speciesCode, String breedCode) {
        if (speciesCode == null || speciesCode.isBlank() || breedCode == null || breedCode.isBlank()) {
            return false;
        }
        return evaluateBoolean(
                "boolean(/catalog/species[@code=$speciesCode]/breeds/breed[@code=$breedCode])",
                Map.of("speciesCode", speciesCode, "breedCode", breedCode));
    }

    public List<VaccineProtocolInfo> getVaccinesBySpecies(String speciesCode) {
        if (!speciesExists(speciesCode)) {
            throw new SpeciesNotFoundException(speciesCode);
        }
        NodeList nodes = evaluateNodeList(
                "/catalog/species[@code=$speciesCode]/vaccineProtocols/protocol",
                Map.of("speciesCode", speciesCode));
        List<VaccineProtocolInfo> result = new ArrayList<>(nodes.getLength());
        for (int i = 0; i < nodes.getLength(); i++) {
            Element el = (Element) nodes.item(i);
            result.add(new VaccineProtocolInfo(
                    el.getAttribute("vaccineCode"),
                    el.getAttribute("name"),
                    Integer.parseInt(el.getAttribute("recommendedAgeWeeks")),
                    Integer.parseInt(el.getAttribute("boosterIntervalMonths")),
                    Boolean.parseBoolean(el.getAttribute("mandatory"))));
        }
        return Collections.unmodifiableList(result);
    }

    public boolean isValidVaccineForSpecies(String speciesCode, String vaccineCode) {
        if (speciesCode == null || speciesCode.isBlank() || vaccineCode == null || vaccineCode.isBlank()) {
            return false;
        }
        return evaluateBoolean(
                "boolean(/catalog/species[@code=$speciesCode]/vaccineProtocols/protocol[@vaccineCode=$vaccineCode])",
                Map.of("speciesCode", speciesCode, "vaccineCode", vaccineCode));
    }

    private static Document loadAndValidate(String xmlResourcePath, String xsdResourcePath) {
        try (InputStream xmlStream = openResource(xmlResourcePath);
             InputStream xsdStream = openResource(xsdResourcePath)) {
            if (xmlStream == null) {
                throw new CatalogException("Ressource XML introuvable dans le classpath : " + xmlResourcePath);
            }
            if (xsdStream == null) {
                throw new CatalogException("Ressource XSD introuvable dans le classpath : " + xsdResourcePath);
            }

            DocumentBuilderFactory dbf = createSecureDocumentBuilderFactory();
            DocumentBuilder builder = dbf.newDocumentBuilder();
            Document document = builder.parse(xmlStream);

            SchemaFactory schemaFactory = SchemaFactory.newInstance(XMLConstants.W3C_XML_SCHEMA_NS_URI);
            schemaFactory.setFeature(XMLConstants.FEATURE_SECURE_PROCESSING, true);
            Schema schema = schemaFactory.newSchema(new StreamSource(xsdStream));
            schema.newValidator().validate(new DOMSource(document));

            return document;
        } catch (ParserConfigurationException | SAXException | IOException ex) {
            throw new CatalogException("Échec de chargement ou de validation XSD du catalogue XML.", ex);
        }
    }

    private static DocumentBuilderFactory createSecureDocumentBuilderFactory() throws ParserConfigurationException {
        DocumentBuilderFactory dbf = DocumentBuilderFactory.newInstance();
        dbf.setNamespaceAware(true);
        dbf.setFeature(XMLConstants.FEATURE_SECURE_PROCESSING, true);
        dbf.setFeature("http://apache.org/xml/features/disallow-doctype-decl", true);
        dbf.setFeature("http://xml.org/sax/features/external-general-entities", false);
        dbf.setFeature("http://xml.org/sax/features/external-parameter-entities", false);
        dbf.setXIncludeAware(false);
        dbf.setExpandEntityReferences(false);
        return dbf;
    }

    private static InputStream openResource(String resourcePath) {
        String normalized = resourcePath.startsWith("/") ? resourcePath.substring(1) : resourcePath;
        ClassLoader contextLoader = Thread.currentThread().getContextClassLoader();
        if (contextLoader != null) {
            InputStream stream = contextLoader.getResourceAsStream(normalized);
            if (stream != null) {
                return stream;
            }
        }
        return CatalogXmlService.class.getResourceAsStream("/" + normalized);
    }

    private NodeList evaluateNodeList(String expression, Map<String, String> variables) {
        try {
            XPath xpath = createXPath(variables);
            return (NodeList) xpath.evaluate(expression, catalogDocument, XPathConstants.NODESET);
        } catch (XPathExpressionException ex) {
            throw new CatalogException("Erreur lors de l'exécution de la requête XPath.", ex);
        }
    }

    private boolean evaluateBoolean(String expression, Map<String, String> variables) {
        try {
            XPath xpath = createXPath(variables);
            return Boolean.TRUE.equals(xpath.evaluate(expression, catalogDocument, XPathConstants.BOOLEAN));
        } catch (XPathExpressionException ex) {
            throw new CatalogException("Erreur lors de l'exécution de la requête XPath.", ex);
        }
    }

    private static XPath createXPath(Map<String, String> variables) {
        XPath xpath = XPathFactory.newInstance().newXPath();
        if (!variables.isEmpty()) {
            xpath.setXPathVariableResolver((QName variableName) -> variables.get(variableName.getLocalPart()));
        }
        return xpath;
    }
}
