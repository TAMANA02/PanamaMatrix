
package validation;

import memory.OffHeapMemoryAllocation;

import storage.numeric.OffHeapFloatStorage;
import storage.numeric.StoredMarketData;
import storage.numeric.MarketDataBatch;

import validation.DummyMarketDataGenerator;

import java.util.Optional;
import java.util.Scanner;

public class FloatStorageSession {



    private static final long INITIAL_OBSERVATIONS = 10000;

    public static void main(String[] args) {

        System.out.println(
                "\n========== OFF-HEAP PRICING ENGINE SESSION =========="
        );

        /*
         * The Arena remains open for the entire interactive session.
         * Memory is released only when this try block finishes.
         */
        try (OffHeapMemoryAllocation allocation =
                     new OffHeapMemoryAllocation()) {

            // STEP 1: Allocate native memory.
            allocation.allocateMemory();

            // STEP 2: Create storage over the same allocation.
            OffHeapFloatStorage storage =
                    new OffHeapFloatStorage(
                            allocation.getAllocatedSegment()

                    );

            // STEP 3: Insert initial dummy observations.
            System.out.println("\nGenerating initial dummy observations...");

            DummyMarketDataGenerator.generate(
                    storage,
                    INITIAL_OBSERVATIONS
            );

            System.out.println(
                    "Initial observations inserted: "
                            + storage.getTotalWritten()
            );

            System.out.println(
                    "Oldest retained sequence: "
                            + storage.getOldestSequence()
            );

            System.out.println(
                    "Newest retained sequence: "
                            + storage.getNewestSequence()
            );

            // STEP 4: Start the interactive session.
            runCommandLoop(storage);

        } catch (Exception e) {

            System.err.println(
                    "Session error: " + e.getMessage()
            );

            e.printStackTrace();

        }

        /*
         * The try-with-resources block has ended.
         * OffHeapMemoryAllocation.close() has been invoked.
         */
        System.out.println(
                "\nPricing engine session terminated."
        );

        System.out.println(
                "Native memory has been released."
        );
    }

    // ==================================================
    // INTERACTIVE COMMAND LOOP
    // ==================================================

    private static void runCommandLoop(
            OffHeapFloatStorage storage) {

        Scanner scanner = new Scanner(System.in);

        long nextSequenceToRead =
                storage.getOldestSequence();

        System.out.println(
                "\nMemory remains allocated and accessible."
        );

        printHelp();

        boolean running = true;

        while (running) {

            System.out.print("\nEngine> ");

            if (!scanner.hasNextLine()) {
                break;
            }

            String input = scanner.nextLine().trim();

            if (input.isEmpty()) {
                continue;
            }

            String[] parts = input.split("\\s+");

            try {

                switch (parts[0].toLowerCase()) {

                    case "help" -> printHelp();

                    case "status" -> displayStatus(storage);

                    case "read" -> {

                        requireArguments(parts, 2);

                        long logicalIndex =
                                Long.parseLong(parts[1]);

                        displayObservation(
                                storage.read(logicalIndex)
                        );
                    }

                    case "seq" -> {

                        requireArguments(parts, 2);

                        long sequence =
                                Long.parseLong(parts[1]);

                        Optional<StoredMarketData> result =
                                storage.readBySequence(sequence);

                        if (result.isPresent()) {
                            displayObservation(result.get());
                        } else {
                            System.out.println(
                                    "This sequence has not arrived yet."
                            );
                        }
                    }

                    case "timestamp" -> {

                        requireArguments(parts, 2);

                        long timestamp =
                                Long.parseLong(parts[1]);

                        Optional<StoredMarketData> result =
                                storage.findByTimestamp(timestamp);

                        if (result.isPresent()) {
                            displayObservation(result.get());
                        } else {
                            System.out.println(
                                    "Timestamp not found in retained memory."
                            );
                        }
                    }

                    case "next" -> {

                        /*
                         * If the consumer has fallen behind the
                         * circular buffer, skip overwritten sequences.
                         */
                        if (nextSequenceToRead <
                                storage.getOldestSequence()) {

                            System.out.println(
                                    "Consumer fell behind. "
                                            + "Skipped overwritten sequences."
                            );

                            nextSequenceToRead =
                                    storage.getOldestSequence();
                        }

                        Optional<StoredMarketData> result =
                                storage.readBySequence(
                                        nextSequenceToRead
                                );

                        if (result.isPresent()) {

                            displayObservation(result.get());

                            nextSequenceToRead++;

                        } else {

                            System.out.println(
                                    "No newer observation is available."
                            );
                        }
                    }

                    case "batch" -> {

                        requireArguments(parts, 3);

                        long firstSequence =
                                Long.parseLong(parts[1]);

                        long requestedCount =
                                Long.parseLong(parts[2]);

                        Optional<MarketDataBatch> result =
                                storage.readContiguousBatch(
                                        firstSequence,
                                        requestedCount
                                );

                        if (result.isPresent()) {

                            displayBatch(result.get());

                        } else {

                            System.out.println(
                                    "No observations are available."
                            );
                        }
                    }

                    case "generate" -> {

                        requireArguments(parts, 2);

                        long count =
                                Long.parseLong(parts[1]);

                        long start = System.nanoTime();

                        DummyMarketDataGenerator.generate(
                                storage,
                                count
                        );

                        long elapsed =
                                System.nanoTime() - start;

                        System.out.println(
                                "[PASS] Generated " + count
                                        + " additional observations."
                        );

                        System.out.printf(
                                "Time: %.3f ms%n",
                                elapsed / 1_000_000.0
                        );
                    }

                    case "quit", "exit" -> {

                        System.out.println(
                                "Closing pricing engine session..."
                        );

                        running = false;
                    }

                    default -> System.out.println(
                            "Unknown command. Type help."
                    );
                }

            } catch (NumberFormatException e) {

                System.out.println(
                        "Invalid numerical argument."
                );

            } catch (IllegalArgumentException |
                     IndexOutOfBoundsException e) {

                System.out.println(
                        "Access rejected: " + e.getMessage()
                );

            } catch (Exception e) {

                System.out.println(
                        "Operation failed: " + e.getMessage()
                );
            }
        }
    }

    // ==================================================
    // DISPLAY ONE OBSERVATION
    // ==================================================

    private static void displayObservation(
            StoredMarketData data) {

        System.out.println("\nMarket observation");

        System.out.println(
                "Sequence: " + data.sequence()
        );

        System.out.println(
                "Timestamp: " + data.timestamp()
        );

        System.out.println(
                "Bid: " + data.bid()
        );

        System.out.println(
                "Ask: " + data.ask()
        );

        System.out.println(
                "Bid Quantity: " + data.bidQty()
        );

        System.out.println(
                "Ask Quantity: " + data.askQty()
        );
    }

    // ==================================================
    // DISPLAY BATCH INFORMATION
    // ==================================================

    private static void displayBatch(
            MarketDataBatch batch) {

        System.out.println("\nContiguous memory batch");

        System.out.println(
                "First sequence: " + batch.firstSequence()
        );

        System.out.println(
                "Number of observations: " + batch.elementCount()
        );

        System.out.println(
                "Bid segment bytes: "
                        + batch.bidPrices().byteSize()
        );

        System.out.println(
                "Ask segment bytes: "
                        + batch.askPrices().byteSize()
        );

        // Display up to three observations from the batch.
        long displayCount = Math.min(
                batch.elementCount(),
                3
        );

        for (long i = 0; i < displayCount; i++) {

            System.out.printf(
                    "Sequence %d | Timestamp %d | Bid %.3f | Ask %.3f%n",
                    batch.firstSequence() + i,
                    batch.timestampAt(i),
                    batch.bidAt(i),
                    batch.askAt(i)
            );
        }

        System.out.println(
                "Batch is available as read-only MemorySegment views."
        );
    }

    // ==================================================
    // DISPLAY ENGINE STATUS
    // ==================================================

    private static void displayStatus(
            OffHeapFloatStorage storage) {

        System.out.println("\n========== ENGINE STATUS ==========");

        System.out.println(
                "Total observations written: "
                        + storage.getTotalWritten()
        );

        System.out.println(
                "Currently retained: "
                        + storage.getStoredCount()
        );

        System.out.println(
                "Retention capacity: "
                        + storage.getCapacity()
        );

        System.out.println(
                "Oldest sequence: "
                        + storage.getOldestSequence()
        );

        System.out.println(
                "Newest sequence: "
                        + storage.getNewestSequence()
        );

        System.out.println(
                "Allocated memory: "
                        + storage.getAllocatedBytes()
                        + " bytes"
        );
        System.out.println(
                "Memory utilization: "
                        + String.format(
                        "%.2f%%",
                        storage.getMemoryUtilization()
                )
        );

        System.out.println(
                "Remaining capacity: "
                        + storage.getRemainingCapacity()
        );

        System.out.println(
                "Storage state: "
                        + storage.getStorageState()
        );

        System.out.println("===================================");
    }

    // ==================================================
    // COMMAND VALIDATION
    // ==================================================

    private static void requireArguments(
            String[] parts,
            int expectedCount) {

        if (parts.length != expectedCount) {

            throw new IllegalArgumentException(
                    "Invalid command arguments. Type help."
            );
        }
    }

    // ==================================================
    // COMMAND HELP
    // ==================================================

    private static void printHelp() {

        System.out.println("\nAvailable commands:");

        System.out.println("status");
        System.out.println("read <logical-index>");
        System.out.println("seq <sequence-number>");
        System.out.println("timestamp <epoch-milliseconds>");
        System.out.println("next");
        System.out.println("batch <first-sequence> <count>");
        System.out.println("generate <number-of-observations>");
        System.out.println("help");
        System.out.println("quit");

        System.out.println(
                "\nEnter quit to release native memory."
        );
    }
}