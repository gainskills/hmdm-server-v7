import org.w3c.dom.Document;
import org.w3c.dom.Element;
import org.xml.sax.SAXParseException;
import org.xml.sax.helpers.DefaultHandler;

import javax.xml.XMLConstants;
import javax.xml.parsers.DocumentBuilderFactory;
import javax.xml.transform.TransformerFactory;
import javax.xml.transform.dom.DOMSource;
import javax.xml.transform.stream.StreamResult;
import java.nio.file.Files;
import java.nio.file.Path;
import java.nio.file.StandardCopyOption;
import java.util.Properties;

/** Fill the MFA key after Maven filtering, without XML injection or recursive property expansion. */
class RenderContext {
    public static void main(String[] args) throws Exception {
        Path context = Path.of(args[0]);
        Properties properties = new Properties();
        try (var reader = Files.newBufferedReader(Path.of(args[1]))) {
            properties.load(reader);
        }
        var factory = DocumentBuilderFactory.newDefaultInstance();
        factory.setAttribute(XMLConstants.ACCESS_EXTERNAL_DTD, "");
        factory.setAttribute(XMLConstants.ACCESS_EXTERNAL_SCHEMA, "");
        var builder = factory.newDocumentBuilder();
        // Parser messages can contain credentials from the generated XML.
        builder.setErrorHandler(new DefaultHandler() {
            @Override
            public void error(SAXParseException exception) throws SAXParseException {
                throw exception;
            }

            @Override
            public void fatalError(SAXParseException exception) throws SAXParseException {
                throw exception;
            }
        });
        Document document;
        try {
            document = builder.parse(context.toFile());
        } catch (SAXParseException exception) {
            // Do not retain the cause: its message may include secret input.
            throw new IllegalStateException("Invalid generated Tomcat context XML at line "
                    + exception.getLineNumber() + ", column " + exception.getColumnNumber());
        }
        var parameters = document.getElementsByTagName("Parameter");
        boolean found = false;
        for (int i = 0; i < parameters.getLength(); i++) {
            var parameter = (Element) parameters.item(i);
            if ("twofactor.encryption.key".equals(parameter.getAttribute("name"))) {
                parameter.setAttribute("value", properties.getProperty("twofactor.encryption.key", ""));
                found = true;
            }
        }
        if (!found) throw new IllegalStateException("Missing MFA key parameter in context template");
        var transformers = TransformerFactory.newDefaultInstance();
        transformers.setAttribute(XMLConstants.ACCESS_EXTERNAL_DTD, "");
        transformers.setAttribute(XMLConstants.ACCESS_EXTERNAL_STYLESHEET, "");
        Path output = Files.createTempFile(context.getParent(), "context-key-", ".xml");
        try {
            try (var stream = Files.newOutputStream(output)) {
                transformers.newTransformer().transform(new DOMSource(document), new StreamResult(stream));
            }
            Files.move(output, context, StandardCopyOption.REPLACE_EXISTING);
        } finally {
            Files.deleteIfExists(output);
        }
    }
}
