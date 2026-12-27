
package memory;

import java.lang.foreign.Arena;
import java.lang.foreign.MemorySegment;

import Exception.MemoryAllocationException;
import Exception.MemoryNotAllocatedException;

public class OffHeapMemoryAllocation implements AutoCloseable {

    private static final long CACHE_LINE_ALIGNMENT = 64L;

    protected Arena arena;
    protected MemorySegment offHeapBlock;

    private boolean closed = false;

    // ==================================================
    // 1. ALLOCATE MEMORY
    // ==================================================

    public void allocateMemory() {

        if (closed) {
            throw new MemoryNotAllocatedException(
                    "Allocator is closed and cannot allocate memory again."
            );
        }

        if (arena != null) {
            throw new IllegalStateException(
                    "Memory has already been allocated."
            );
        }

        MemorySizeSelector.AllocationDecision decision;

        try {

            decision = MemorySizeSelector.selectForCurrentSystem();

        } catch (IllegalArgumentException | IllegalStateException e) {

            throw new MemoryAllocationException(
                    "Unable to select a safe native memory allocation.",
                    e
            );
        }

        long requestedBytes = decision.selectedBytes();

        Arena newArena = Arena.ofShared();

        try {

            MemorySegment newBlock = newArena.allocate(
                    requestedBytes,
                    CACHE_LINE_ALIGNMENT
            );

            if (newBlock.byteSize() != requestedBytes) {
                throw new IllegalStateException(
                        "Allocated size differs from requested size."
                );
            }


            this.arena = newArena;
            this.offHeapBlock = newBlock;
            System.out.println("Off-heap memory allocated successfully.");
            System.out.println("Arena Type: Shared");
            System.out.println("Allocated Bytes: " + offHeapBlock.byteSize());

            System.out.println("\n========== NATIVE MEMORY ALLOCATION ==========");

            System.out.println(
                    "Detected total RAM: "
                            + decision.totalMemoryBytes()
                            / (1024L * 1024L)
                            + " MB"
            );

            System.out.println(
                    "Detected free RAM: "
                            + decision.freeMemoryBytes()
                            / (1024L * 1024L)
                            + " MB"
            );

            System.out.println(
                    "Selected allocation: "
                            + decision.selectedMegabytes()
                            + " MB"
            );

            System.out.println(
                    "Actual allocated size: "
                            + newBlock.byteSize()
                            + " bytes"
            );

            System.out.println(
                    "Memory alignment: "
                            + CACHE_LINE_ALIGNMENT
                            + " bytes"
            );

            System.out.println("Native memory allocated successfully.");

            System.out.println("==============================================");

        } catch (OutOfMemoryError e) {

            closeFailedArena(newArena, e);
            throw e;

        } catch (IllegalArgumentException | IllegalStateException e) {

            closeFailedArena(newArena, e);

            throw new MemoryAllocationException(
                    "Failed to allocate "
                            + requestedBytes
                            + " bytes of native memory.",
                    e
            );
        }
    }


    // ==================================================
    // 2. CLEAN UP FAILED ALLOCATION
    // ==================================================

    private void closeFailedArena(
            Arena failedArena,
            Throwable originalError) {

        try {
            failedArena.close();

        } catch (RuntimeException closeError) {

            originalError.addSuppressed(closeError);
        }
    }


    // ==================================================
    // 3. INTERNAL MEMORY ACCESS
    // ==================================================

    protected MemorySegment getMemorySegment() {

        if (closed || arena == null || offHeapBlock == null) {

            throw new MemoryNotAllocatedException(
                    "Off-heap memory is unavailable."
            );
        }

        if (!arena.scope().isAlive()) {

            throw new MemoryNotAllocatedException(
                    "Off-heap memory has already been released."
            );
        }

        return offHeapBlock;
    }


    // ==================================================
    // 4. PROVIDE MEMORY TO STORAGE COMPONENTS
    // ==================================================

    public MemorySegment getAllocatedSegment() {

        return getMemorySegment();
    }


    // ==================================================
    // 5. GET ALLOCATED SIZE
    // ==================================================

    public long getAllocatedMemoryBytes() {

        return getMemorySegment().byteSize();
    }


    // ==================================================
    // 6. RELEASE MEMORY
    // ==================================================

    @Override
    public void close() {

        if (closed) {
            return;
        }

        if (arena != null) {

            arena.close();

            arena = null;
            offHeapBlock = null;
        }

        closed = true;

        System.out.println("Off-heap memory released.");
    }
}
