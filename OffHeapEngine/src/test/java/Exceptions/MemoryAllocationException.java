package Exceptions;

public class MemoryAllocationException extends RuntimeException {
    public MemoryAllocationException(String message, Throwable cause) {
        super(message, cause);
    }
}
