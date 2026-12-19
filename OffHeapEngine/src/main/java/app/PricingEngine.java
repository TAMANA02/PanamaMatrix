
package app;

import memory.OffHeapMemoryAllocation;
import storage.numeric.OffHeapFloatStorage;

public class PricingEngine {

    public static void main(String[] args) {

        try (OffHeapMemoryAllocation allocation =
                     new OffHeapMemoryAllocation()) {

            // Step 1: Allocate native memory.
            allocation.allocateMemory();

            // Step 2: Create numerical storage over
            // the already allocated MemorySegment.
            OffHeapFloatStorage marketStorage =
                    new OffHeapFloatStorage(
                            allocation.getAllocatedSegment()
                    );

            // Step 3: Display storage configuration.
            System.out.println("\n========== PRICING ENGINE ==========");

            System.out.println(
                    "Allocated memory: "
                            + allocation.getAllocatedMemoryBytes()
                            + " bytes"
            );

            System.out.println(
                    "Maximum observation capacity: "
                            + marketStorage.getCapacity()
            );

            System.out.println(
                    "Storage format: Float-based SoA"
            );

            System.out.println(
                    "Data ingestion: Awaiting market data input"
            );

            System.out.println("====================================");

            /*
             * Future workflow:
             *
             * Market data source
             *        |
             *        v
             * marketStorage.insert(...)
             *        |
             *        v
             * Monte Carlo calculations
             *
             * Dummy data remains in src/test/java.
             */

        } catch (Exception e) {

            System.err.println(
                    "Pricing engine error: " + e.getMessage()
            );

            e.printStackTrace();

        } catch (OutOfMemoryError e) {

            System.err.println(
                    "Native memory allocation failed: "
                            + e.getMessage()
            );

            throw e;
        }
    }
}
