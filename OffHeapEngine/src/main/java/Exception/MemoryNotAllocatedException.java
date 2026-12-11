package Exception;

public class MemoryNotAllocatedException extends IllegalStateException {
    public MemoryNotAllocatedException(String message) {
        super(message);
    }

}