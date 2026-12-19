import memory.MemorySizeSelector;

public class MemorySizeSelectorTest {

    private static final long MB = 1024L * 1024L;
    private static final long GB = 1024L * MB;

    public static void main(String[] args) {

        // Test 1: 4 GB total, 2 GB free.
        testScenario(
                "4 GB machine",
                4 * GB,
                2 * GB,
                256
        );

        // Test 2: 8 GB total, 4 GB free.
        testScenario(
                "8 GB machine",
                8 * GB,
                4 * GB,
                512
        );

        // Test 3: 8 GB total, only 1 GB free.
        testScenario(
                "8 GB machine with low free memory",
                8 * GB,
                1 * GB,
                256
        );

        // Test 4: 16 GB total, 8 GB free.
        testScenario(
                "16 GB machine",
                16 * GB,
                8 * GB,
                1024
        );

        // Test 5: 32 GB total, 16 GB free.
        testScenario(
                "32 GB machine",
                32 * GB,
                16 * GB,
                2048
        );

        // Test 6: Insufficient free memory.
        testInsufficientMemory();

        // Test 7: Invalid memory information.
        testInvalidMemory();

        // Test actual computer memory information.
        testCurrentSystem();

        System.out.println("\n======================================");
        System.out.println("ALL MEMORY SELECTION TESTS COMPLETED");
        System.out.println("======================================");
    }


    private static void testScenario(
            String name,
            long total,
            long free,
            long expectedMB) {

        MemorySizeSelector.AllocationDecision decision =
                MemorySizeSelector.selectAllocation(total, free);

        long actualMB = decision.selectedMegabytes();

        if (actualMB != expectedMB) {

            throw new AssertionError(
                    name + " failed. Expected "
                            + expectedMB + " MB, got "
                            + actualMB + " MB."
            );
        }

        System.out.println(
                "[PASS] " + name
                        + " -> Selected: " + actualMB + " MB"
        );
    }


    private static void testInsufficientMemory() {

        try {

            MemorySizeSelector.selectAllocation(
                    8 * GB,
                    512 * MB
            );

            throw new AssertionError(
                    "Expected insufficient-memory exception."
            );

        } catch (IllegalStateException e) {

            System.out.println(
                    "[PASS] Insufficient memory rejected."
            );
        }
    }


    private static void testInvalidMemory() {

        try {

            MemorySizeSelector.selectAllocation(
                    8 * GB,
                    10 * GB
            );

            throw new AssertionError(
                    "Invalid memory values were accepted."
            );

        } catch (IllegalArgumentException e) {

            System.out.println(
                    "[PASS] Invalid memory information rejected."
            );
        }
    }


    private static void testCurrentSystem() {

        System.out.println("\n--- ACTUAL SYSTEM MEMORY ---");

        MemorySizeSelector.AllocationDecision decision =
                MemorySizeSelector.selectForCurrentSystem();

        System.out.println(
                "Total RAM: "
                        + decision.totalMemoryBytes() / GB
                        + " GB"
        );

        System.out.println(
                "Free RAM: "
                        + decision.freeMemoryBytes() / MB
                        + " MB"
        );

        System.out.println(
                "Total RAM allocation limit: "
                        + decision.totalMemoryLimitBytes() / MB
                        + " MB"
        );

        System.out.println(
                "Free RAM allocation budget: "
                        + decision.freeMemoryBudgetBytes() / MB
                        + " MB"
        );

        System.out.println(
                "Selected allocation: "
                        + decision.selectedMegabytes()
                        + " MB"
        );

        System.out.println(
                "[PASS] Current system allocation selection."
        );
    }
}
