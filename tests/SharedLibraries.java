import org.apache.activemq.artemis.core.persistence.impl.journal.OperationContextImpl;

// Run with the staged Tomcat libraries only. Maven's test classpath includes excluded JARs.
class SharedLibraries {
    public static void main(String[] args) {
        new OperationContextImpl(Runnable::run);
    }
}
