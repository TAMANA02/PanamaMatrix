import Exception.MemoryAllocationException;
import Exception.MemoryNotAllocatedException;
import java.lang.foreign.Arena;
import java.lang.foreign.MemorySegment;

public class OffHeapMemoryAllocation implements AutoCloseable {

    protected static final long OFF_HEAP_MEMORY_BYTES =
            256L * 1024L * 1024L;

    protected static final long CACHE_LINE_ALIGNMENT = 64L;

    protected Arena arena;
    protected MemorySegment offHeapBlock;

    private boolean closed = false;

    public void allocateMemory() {

        if (closed) {
            throw new MemoryNotAllocatedException(
                    "Memory has been closed and cannot be allocated again."
            );
        }

        if (arena != null) {
            throw new IllegalStateException(
                    "Memory has already been allocated."
            );
        }

        Arena newArena = Arena.ofConfined();

        try {
            MemorySegment newBlock = newArena.allocate(
                    OFF_HEAP_MEMORY_BYTES,
                    CACHE_LINE_ALIGNMENT
            );

            this.arena = newArena;
            this.offHeapBlock = newBlock;

            System.out.println(
                    "Successfully allocated "
                            + (OFF_HEAP_MEMORY_BYTES / (1024 * 1024))
                            + " MB of off-heap memory."
            );

        } catch (IllegalArgumentException |
                 OutOfMemoryError |
                 IllegalStateException e) {

            try {
                newArena.close();
            } catch (RuntimeException closeError) {
                e.addSuppressed(closeError);
            }

            if (e instanceof OutOfMemoryError error) {
                throw error;
            }

            throw new MemoryAllocationException(
                    "Failed to allocate native memory.", e
            );
        }
    }

    protected MemorySegment getMemorySegment() {

        if (closed || arena == null || offHeapBlock == null) {
            throw new MemoryNotAllocatedException(
                    "Off-heap memory is not available."
            );
        }

        if (!arena.scope().isAlive()) {
            throw new MemoryNotAllocatedException(
                    "Off-heap memory has already been released."
            );
        }

        return offHeapBlock;
    }

    @Override
    public void close() {

        if (closed) {
            return;
        }

        closed = true;

        if (arena != null) {
            try {
                arena.close();
            } finally {
                arena = null;
                offHeapBlock = null;
            }
        }

        System.out.println("Off-heap memory released.");
    }
}
