package memory;

import java.lang.management.ManagementFactory;

import com.sun.management.OperatingSystemMXBean;

/**
 * Detects system memory and selects an appropriate
 * off-heap memory allocation size.
 *
 * This class only selects the allocation size.
 * It does not allocate native memory.
 */
public final class MemorySizeSelector {

    // Binary memory units.
    private static final long MB = 1024L * 1024L;
    private static final long GB = 1024L * MB;

    // Supported allocation sizes.
    private static final long[] ALLOCATION_TIERS = {
            256L * MB,
            512L * MB,
            1024L * MB,
            2048L * MB
    };

    /*
     * Application safety policies.
     *
     * Total RAM limit: 1/16 of total memory.
     * Free memory budget: 25% of currently free memory.
     */
    private static final long TOTAL_MEMORY_DIVISOR = 16L;
    private static final long FREE_MEMORY_DIVISOR = 4L;


    // Prevent object creation.
    private MemorySizeSelector() {
    }


    // ==================================================
    // 1. DETECT SYSTEM MEMORY AND SELECT ALLOCATION
    // ==================================================

    public static AllocationDecision selectForCurrentSystem() {

        java.lang.management.OperatingSystemMXBean baseBean =
                ManagementFactory.getOperatingSystemMXBean();

        /*
         * Obtain the extended operating system MXBean.
         * It exposes total and free physical memory information.
         */
        if (!(baseBean instanceof OperatingSystemMXBean osBean)) {

            throw new IllegalStateException(
                    "System memory information is not supported "
                            + "by this JVM implementation."
            );
        }

        long totalMemory = osBean.getTotalMemorySize();

        long freeMemory = osBean.getFreeMemorySize();

        return selectAllocation(totalMemory, freeMemory);
    }


    // ==================================================
    // 2. SELECT ALLOCATION USING MEMORY VALUES
    // ==================================================

    /*
     * This overloaded method also allows us to test
     * the selection algorithm with predefined RAM values.
     */
    public static AllocationDecision selectAllocation(
            long totalMemory,
            long freeMemory) {

        // Validate detected memory information.
        if (totalMemory <= 0) {

            throw new IllegalArgumentException(
                    "Total system memory must be positive."
            );
        }

        if (freeMemory < 0 || freeMemory > totalMemory) {

            throw new IllegalArgumentException(
                    "Invalid free memory value."
            );
        }


        // Calculate maximum allowed allocation based on total RAM.
        long totalMemoryLimit =
                totalMemory / TOTAL_MEMORY_DIVISOR;


        // Calculate conservative budget based on free RAM.
        long freeMemoryBudget =
                freeMemory / FREE_MEMORY_DIVISOR;


        // Apply both memory restrictions.
        long availableBudget = Math.min(
                totalMemoryLimit,
                freeMemoryBudget
        );


        // Select the largest supported allocation tier.
        long selectedAllocation = 0;

        for (int i = ALLOCATION_TIERS.length - 1; i >= 0; i--) {

            if (ALLOCATION_TIERS[i] <= availableBudget) {

                selectedAllocation = ALLOCATION_TIERS[i];

                break;
            }
        }


        // Ensure the minimum supported allocation is possible.
        if (selectedAllocation == 0) {

            throw new IllegalStateException(
                    "Insufficient memory for the minimum "
                            + "256 MB off-heap allocation. "
                            + "Total RAM: " + toMB(totalMemory)
                            + " MB, Free RAM: " + toMB(freeMemory)
                            + " MB."
            );
        }


        // Return the complete allocation decision.
        return new AllocationDecision(
                totalMemory,
                freeMemory,
                totalMemoryLimit,
                freeMemoryBudget,
                selectedAllocation
        );
    }


    // ==================================================
    // 3. CONVERT BYTES INTO MB
    // ==================================================

    private static long toMB(long bytes) {

        return bytes / MB;
    }


    // ==================================================
    // 4. ALLOCATION DECISION
    // ==================================================

    public record AllocationDecision(

            long totalMemoryBytes,

            long freeMemoryBytes,

            long totalMemoryLimitBytes,

            long freeMemoryBudgetBytes,

            long selectedBytes

    ) {

        public long selectedMegabytes() {

            return selectedBytes / MB;
        }

        public long selectedGigabytes() {

            return selectedBytes / GB;
        }
    }
}
