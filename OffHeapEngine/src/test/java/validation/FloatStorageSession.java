package validation;

import api.processing.VectorProcessingService;
import memory.OffHeapMemoryAllocation;
import processing.vector.ProcessedData;
import processing.vector.VectorDataService;
import storage.numeric.ConsumerRegistration;
import storage.numeric.MarketDataBatch;
import storage.numeric.OffHeapFloatStorage;
import storage.numeric.StoredMarketData;

import java.lang.foreign.Arena;
import java.util.Optional;
import java.util.Scanner;

public class FloatStorageSession {

    private static final long INITIAL_OBSERVATIONS = 10000L;
    private static final long DEFAULT_BATCH_SIZE = 256L;

    public static void main(String[] args) {

        System.out.println(
                "\n========== OFF-HEAP PRICING ENGINE SESSION =========="
        );

        try (OffHeapMemoryAllocation allocation =
                     new OffHeapMemoryAllocation()) {

            allocation.allocateMemory();

            OffHeapFloatStorage storage =
                    new OffHeapFloatStorage(
                            allocation.getAllocatedSegment()
                    );

            /*
             * Register both consumers before generating data.
             * Both consumers start at the oldest retained sequence (zero).
             */
            ConsumerRegistration vectorConsumer =
                    storage.registerConsumer("Vector API");

            ConsumerRegistration nativeConsumer =
                    storage.registerConsumer("Native Maths");

            System.out.println(
                    "Registered consumers: "
                            + storage.getRegisteredConsumerCount()
            );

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

            try (Arena outputArena = Arena.ofShared()) {

                VectorProcessingService vectorService =
                        new VectorDataService(storage, outputArena);

                try {
                    runCommandLoop(
                            storage,
                            vectorService,
                            vectorConsumer,
                            nativeConsumer
                    );
                } finally {
                    /*
                     * Stop the consumers before deregistering them.
                     * This console session is single-threaded, so no batch
                     * operation remains in progress when the loop exits.
                     */
                    storage.deregisterConsumer(vectorConsumer);
                    storage.deregisterConsumer(nativeConsumer);
                }
            }

        } catch (Exception e) {
            System.err.println("Session error: " + e.getMessage());
            e.printStackTrace();
        }

        System.out.println("\nPricing engine session terminated.");
        System.out.println("Native memory has been released.");
    }

    private static void runCommandLoop(
            OffHeapFloatStorage storage,
            VectorProcessingService vectorService,
            ConsumerRegistration vectorConsumer,
            ConsumerRegistration nativeConsumer
    ) {
        Scanner scanner = new Scanner(System.in);

        System.out.println("\nMemory remains allocated and accessible.");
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

                    case "status" -> displayStatus(
                            storage, vectorConsumer, nativeConsumer
                    );

                    case "read" -> {
                        requireArguments(parts, 2);
                        long logicalIndex = Long.parseLong(parts[1]);
                        displayObservation(storage.read(logicalIndex));
                    }

                    case "seq" -> {
                        requireArguments(parts, 2);
                        long sequence = Long.parseLong(parts[1]);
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
                        long timestamp = Long.parseLong(parts[1]);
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

                    /*
                     * "next" demonstrates one-observation consumption by
                     * the native-maths consumer's independent cursor.
                     */
                    case "next" -> consumeNativeBatch(
                            storage, nativeConsumer, 1L
                    );

                    /*
                     * "native <count>" demonstrates a native consumer
                     * receiving a read-only MemorySegment batch. The actual
                     * native calculation is still owned by the native module.
                     */
                    case "native" -> {
                        requireArguments(parts, 2);
                        long count = Long.parseLong(parts[1]);
                        consumeNativeBatch(storage, nativeConsumer, count);
                    }

                    case "batch" -> {
                        requireArguments(parts, 3);
                        long firstSequence = Long.parseLong(parts[1]);
                        long requestedCount = Long.parseLong(parts[2]);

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
                        long count = Long.parseLong(parts[1]);

                        if (count <= 0) {
                            throw new IllegalArgumentException(
                                    "Count must be positive."
                            );
                        }

                        long start = System.nanoTime();
                        DummyMarketDataGenerator.generate(storage, count);
                        long elapsed = System.nanoTime() - start;

                        System.out.println(
                                "[PASS] Generated " + count
                                        + " additional observations."
                        );
                        System.out.printf(
                                "Time: %.3f ms%n",
                                elapsed / 1_000_000.0
                        );
                    }

                    case "vector" -> {
                        requireArguments(parts, 2);
                        long requestedCount = Long.parseLong(parts[1]);

                        if (requestedCount <= 0) {
                            throw new IllegalArgumentException(
                                    "Batch size must be positive."
                            );
                        }

                        Optional<MarketDataBatch> optionalBatch =
                                storage.readNextBatch(
                                        vectorConsumer,
                                        requestedCount
                                );

                        if (optionalBatch.isEmpty()) {
                            System.out.println(
                                    "No new observations for Vector API."
                            );
                            break;
                        }

                        MarketDataBatch batch = optionalBatch.get();

                        /*
                         * Process the exact batch returned for this consumer.
                         * Do not fetch again through the legacy cursor.
                         */
                        ProcessedData result =
                                vectorService.process(batch);

                        long nextSequence = Math.addExact(
                                result.firstSequence(),
                                result.elementCount()
                        );

                        // Acknowledge only after processing has completed.
                        storage.acknowledge(
                                vectorConsumer,
                                nextSequence
                        );

                        displayProcessedData(result);

                        System.out.println(
                                "Vector API next sequence: "
                                        + vectorConsumer.nextSequence()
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
                System.out.println("Invalid numerical argument.");
            } catch (IllegalArgumentException |
                     IndexOutOfBoundsException e) {
                System.out.println("Access rejected: " + e.getMessage());
            } catch (IllegalStateException e) {
                System.out.println(
                        "Storage operation rejected: " + e.getMessage()
                );
            } catch (Exception e) {
                System.out.println("Operation failed: " + e.getMessage());
            }
        }
    }

    private static void consumeNativeBatch(
            OffHeapFloatStorage storage,
            ConsumerRegistration consumer,
            long requestedCount
    ) {
        if (requestedCount <= 0) {
            throw new IllegalArgumentException(
                    "Batch size must be positive."
            );
        }

        Optional<MarketDataBatch> optionalBatch =
                storage.readNextBatch(consumer, requestedCount);

        if (optionalBatch.isEmpty()) {
            System.out.println(
                    "No new observations for " + consumer.name() + "."
            );
            return;
        }

        MarketDataBatch batch = optionalBatch.get();
        displayBatch(batch);

        long nextSequence = Math.addExact(
                batch.firstSequence(),
                batch.elementCount()
        );

        /*
         * This console command acknowledges after displaying/inspecting the
         * batch. A real native consumer should acknowledge only after its
         * native processing has stopped using the underlying memory views.
         */
        storage.acknowledge(consumer, nextSequence);

        System.out.println(
                consumer.name() + " acknowledged through sequence "
                        + (nextSequence - 1)
        );
        System.out.println(
                consumer.name() + " next sequence: "
                        + consumer.nextSequence()
        );
    }

    private static void displayProcessedData(ProcessedData result) {
        System.out.println("\n========== VECTOR API RESULTS ==========");
        System.out.println("First sequence: " + result.firstSequence());
        System.out.println(
                "Processed observations: " + result.elementCount()
        );

        long displayCount = Math.min(result.elementCount(), 10L);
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

        System.out.println("========================================");
    }

    private static void displayObservation(StoredMarketData data) {
        System.out.println("\nMarket observation");
        System.out.println("Sequence: " + data.sequence());
        System.out.println("Timestamp: " + data.timestamp());
        System.out.println("Bid: " + data.bid());
        System.out.println("Ask: " + data.ask());
        System.out.println("Bid quantity: " + data.bidQty());
        System.out.println("Ask quantity: " + data.askQty());
    }

    private static void displayBatch(MarketDataBatch batch) {
        System.out.println("\n========== MARKET DATA BATCH ==========");
        System.out.println("First sequence: " + batch.firstSequence());
        System.out.println("Elements: " + batch.elementCount());
        System.out.println(
                "Timestamp segment bytes: " + batch.timestamps().byteSize()
        );
        System.out.println(
                "Bid segment bytes: " + batch.bidPrices().byteSize()
        );
        System.out.println(
                "Ask segment bytes: " + batch.askPrices().byteSize()
        );

        long displayCount = Math.min(batch.elementCount(), 3L);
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
                "Batch is exposed as read-only MemorySegment views."
        );
    }

    private static void displayStatus(
            OffHeapFloatStorage storage,
            ConsumerRegistration vectorConsumer,
            ConsumerRegistration nativeConsumer
    ) {
        long published = storage.getPublishedSequence();

        System.out.println("\n========== ENGINE STATUS ==========");
        System.out.println("Published sequence: " + published);
        System.out.println("Total observations written: "
                + storage.getTotalWritten());
        System.out.println("Currently retained: "
                + storage.getStoredCount());
        System.out.println("Retention capacity: "
                + storage.getCapacity());
        System.out.println("Oldest sequence: "
                + storage.getOldestSequence());
        System.out.println("Newest sequence: "
                + storage.getNewestSequence());
        System.out.println("Remaining safe capacity: "
                + storage.getRemainingCapacity());
        System.out.println("Storage state: "
                + storage.getStorageState());

        System.out.println("\nRegistered consumers:");
        displayConsumerStatus(vectorConsumer, published);
        displayConsumerStatus(nativeConsumer, published);

        System.out.println(
                "Slowest consumer sequence: "
                        + storage.getMinimumConsumerSequence()
        );
        System.out.println("===================================");
    }

    private static void displayConsumerStatus(
            ConsumerRegistration consumer,
            long published
    ) {
        System.out.println(
                consumer.name()
                        + " | active=" + consumer.isActive()
                        + " | nextSequence=" + consumer.nextSequence()
                        + " | pending=" + (published - consumer.nextSequence())
        );
    }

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

    private static void printHelp() {
        System.out.println("\nAvailable commands:");
        System.out.println("status");
        System.out.println("read <logical-index>              // legacy inspection");
        System.out.println("seq <sequence-number>             // legacy inspection");
        System.out.println("timestamp <epoch-milliseconds>   // inspection");
        System.out.println("next                              // consume one native item");
        System.out.println("native <count>                    // consume native batch");
        System.out.println("batch <first-sequence> <count>    // legacy inspection");
        System.out.println("generate <number-of-observations>");
        System.out.println("vector <count>                    // next Vector API batch");
        System.out.println("help");
        System.out.println("quit");
        System.out.println(
                "\nThe Vector API and Native Maths consumers have independent cursors."
        );
        System.out.println(
                "A slow consumer prevents the producer from overwriting its unread data."
        );
    }
}
