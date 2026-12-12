package Exception;

public class MemoryAllocationException extends RuntimeException {
    public MemoryAllocationException(String message, Throwable cause) {
        super(message, cause);
    }
}