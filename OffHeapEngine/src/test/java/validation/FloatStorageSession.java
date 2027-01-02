
package validation;

import memory.OffHeapMemoryAllocation;

import processing.vector.ProcessedData;
import api.processing.VectorProcessingService;
import processing.vector.VectorDataService;

import storage.numeric.OffHeapFloatStorage;
import storage.numeric.StoredMarketData;
import storage.numeric.MarketDataBatch;

import java.lang.foreign.Arena;
import java.util.Optional;
import java.util.Scanner;

public class FloatStorageSession {

    private static final long INITIAL_OBSERVATIONS = 10000;

    public static void main(String[] args) {

        System.out.println(
                "\n========== OFF-HEAP PRICING ENGINE SESSION =========="
        );

        /*
         * Keep the original allocation open throughout
         * the complete interactive session.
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
            System.out.println(
                    "\nGenerating initial dummy observations..."
            );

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

            /*
             * STEP 4: Create a separate arena for
             * Vector API output memory.
             *
             * This arena remains open throughout
             * the interactive session.
             */
            try (Arena outputArena = Arena.ofShared()) {

                // STEP 5: Create the public processing service.
                VectorProcessingService vectorService =
                        new VectorDataService(
                                storage,
                                outputArena
                        );

                // STEP 6: Start the interactive session.
                runCommandLoop(
                        storage,
                        vectorService
                );
            }

        } catch (Exception e) {

            System.err.println(
                    "Session error: " + e.getMessage()
            );

            e.printStackTrace();
        }

        /*
         * Both resource blocks have now closed.
         * Output memory is released first,
         * followed by the original market-data allocation.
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
            OffHeapFloatStorage storage,
            VectorProcessingService vectorService
    ) {

        Scanner scanner = new Scanner(System.in);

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

                    // ----------------------------------
                    // Read using logical index.
                    // Inspection only; does not consume.
                    // ----------------------------------
                    case "read" -> {

                        requireArguments(parts, 2);

                        long logicalIndex =
                                Long.parseLong(parts[1]);

                        displayObservation(
                                storage.read(logicalIndex)
                        );
                    }

                    // ----------------------------------
                    // Read using absolute sequence.
                    // Inspection only; does not consume.
                    // ----------------------------------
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

                    // ----------------------------------
                    // Search using timestamp.
                    // Inspection only; does not consume.
                    // ----------------------------------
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
                                    "Timestamp not found in available data."
                            );
                        }
                    }

                    // ----------------------------------
                    // Read and consume one observation.
                    // ----------------------------------
                    case "next" -> {

                        long sequence =
                                storage.getConsumedSequence();

                        Optional<StoredMarketData> result =
                                storage.readBySequence(sequence);

                        if (result.isPresent()) {

                            displayObservation(result.get());

                            /*
                             * Acknowledge only after the
                             * observation has been read
                             * and displayed successfully.
                             */
                            storage.advanceConsumedSequence(
                                    sequence + 1
                            );

                            System.out.println(
                                    "Consumer advanced to sequence: "
                                            + storage.getConsumedSequence()
                            );

                        } else {

                            System.out.println(
                                    "No newer observation is available."
                            );
                        }
                    }

                    // ----------------------------------
                    // Read a contiguous batch.
                    // Inspection only; does not consume.
                    // ----------------------------------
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

                    // ----------------------------------
                    // Generate additional dummy data.
                    // ----------------------------------
                    case "generate" -> {

                        requireArguments(parts, 2);

                        long count =
                                Long.parseLong(parts[1]);

                        if (count <= 0) {
                            throw new IllegalArgumentException(
                                    "Count must be positive."
                            );
                        }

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

                    // ----------------------------------
                    // Vector API processing.
                    // Processes and consumes a batch.
                    // ----------------------------------
                    case "vector" -> {

                        requireArguments(parts, 3);

                        long firstSequence =
                                Long.parseLong(parts[1]);

                        long requestedCount =
                                Long.parseLong(parts[2]);

                        long consumedSequence =
                                storage.getConsumedSequence();

                        /*
                         * Enforce sequential consumption.
                         * This session represents one consumer.
                         */
                        if (firstSequence != consumedSequence) {

                            throw new IllegalArgumentException(
                                    "Expected first sequence: "
                                            + consumedSequence
                                            + ". Process batches in sequence order."
                            );
                        }

                        /*
                         * Process the requested batch.
                         * The service returns the actual
                         * number of observations processed.
                         */
                        ProcessedData result =
                                vectorService.processBatch(
                                        firstSequence,
                                        requestedCount
                                );

                        /*
                         * Acknowledge only after successful
                         * Vector API processing.
                         */
                        long nextSequence = Math.addExact(
                                result.firstSequence(),
                                result.elementCount()
                        );

                        storage.advanceConsumedSequence(
                                nextSequence
                        );

                        displayProcessedData(result);

                        System.out.println(
                                "Consumer acknowledged through sequence: "
                                        + (nextSequence - 1)
                        );

                        System.out.println(
                                "Next sequence to consume: "
                                        + storage.getConsumedSequence()
                        );
                    }

                    // ----------------------------------
                    // Exit the session.
                    // ----------------------------------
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

            } catch (IllegalStateException e) {

                System.out.println(
                        "Storage operation rejected: "
                                + e.getMessage()
                );

            } catch (Exception e) {

                System.out.println(
                        "Operation failed: " + e.getMessage()
                );
            }
        }
    }

    // ==================================================
    // DISPLAY VECTOR API RESULTS
    // ==================================================

    private static void displayProcessedData(
            ProcessedData result
    ) {

        System.out.println(
                "\n========== VECTOR API RESULTS =========="
        );

        System.out.println(
                "First sequence: " + result.firstSequence()
        );

        System.out.println(
                "Processed observations: " + result.elementCount()
        );

        long displayCount = Math.min(
                result.elementCount(),
                10
        );

        System.out.println("\nCalculated results:");

        for (long i = 0; i < displayCount; i++) {

            System.out.printf(
                    "Sequence: %d | Mid-price: %.4f | Spread: %.4f%n",
                    result.firstSequence() + i,
                    result.midPriceAt(i),
                    result.spreadAt(i)
            );
        }

        if (result.elementCount() > displayCount) {

            System.out.println(
                    "... " + (result.elementCount() - displayCount)
                            + " more observations processed."
            );
        }

        System.out.println(
                "========================================"
        );
    }

    // ==================================================
    // DISPLAY ONE OBSERVATION
    // ==================================================

    private static void displayObservation(
            StoredMarketData data
    ) {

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
            MarketDataBatch batch
    ) {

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

        // Display up to three observations.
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

        System.out.println(
                "This inspection command does not acknowledge the batch."
        );
    }

    // ==================================================
    // DISPLAY ENGINE STATUS
    // ==================================================

    private static void displayStatus(
            OffHeapFloatStorage storage
    ) {

        long published = storage.getPublishedSequence();
        long consumed = storage.getConsumedSequence();

        System.out.println(
                "\n========== ENGINE STATUS =========="
        );

        System.out.println(
                "Total observations written: "
                        + storage.getTotalWritten()
        );

        System.out.println(
                "Published sequence: " + published
        );

        System.out.println(
                "Consumed sequence: " + consumed
        );

        System.out.println(
                "Unconsumed observations: "
                        + (published - consumed)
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

        System.out.println(
                "==================================="
        );
    }

    // ==================================================
    // COMMAND VALIDATION
    // ==================================================

    private static void requireArguments(
            String[] parts,
            int expectedCount
    ) {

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
        System.out.println("read <logical-index>          // inspect");
        System.out.println("seq <sequence-number>         // inspect");
        System.out.println("timestamp <epoch-milliseconds> // inspect");
        System.out.println("next                          // consume one");
        System.out.println("batch <first-sequence> <count> // inspect only");
        System.out.println("generate <number-of-observations>");
        System.out.println("vector <first-sequence> <count> // process and consume");
        System.out.println("help");
        System.out.println("quit");

        System.out.println(
                "\nEnter quit to release native memory."
        );
    }
}
