import Exception.BufferFullException;
import Exception.InvalidMarketDataException;
import Exception.MemoryAllocationException;

public class PricingEngine {

    public static void main(String[] args) {

        try (TickStorage storage = new OffHeapTickStorage()) {

            storage.allocateMemory();

            storage.insertTick(
                    1733900000000L, 2450.50, 2451.00, 1000, 1200);

            storage.insertTick(
                    1733900001000L, 2451.00, 2451.50, 1500, 900);

            storage.insertTick(
                    1733900002000L, 2451.25, 2451.75, 1200, 1100);

            storage.insertTick(
                    1733900003000L, 2452.00, 2452.50, 1800, 1400);

            storage.insertTick(
                    1733900004000L, 2451.75, 2452.25, 900, 1000);

            storage.insertTick(
                    1733900005000L, 2452.50, 2453.00, 2000, 1700);

            storage.insertTick(
                    1733900006000L, 2453.00, 2453.50, 1600, 1500);

            storage.insertTick(
                    1733900007000L, 2452.75, 2453.25, 1300, 1250);

            storage.insertTick(
                    1733900008000L, 2453.50, 2454.00, 2200, 1900);

            storage.insertTick(
                    1733900009000L, 2454.00, 2454.50, 2500, 2100);


            System.out.println(
                    "\nTotal ticks inserted: "
                            + storage.getTickCount());
            // Step 4: Read directly from MemorySegment
            // and display all stored ticks.
            storage.displayAllTicks();


        } catch (BufferFullException e) {

            System.err.println(
                    "Storage capacity exceeded: " + e.getMessage());

        } catch (InvalidMarketDataException e) {

            System.err.println(
                    "Invalid market data: " + e.getMessage());

        } catch (MemoryAllocationException e) {

            System.err.println(
                    "Memory allocation failed: " + e.getMessage());

        } catch (OutOfMemoryError e) {

            System.err.println(
                    "Critical memory failure: " + e.getMessage());

        } catch (Exception e) {

            System.err.println(
                    "Unexpected engine error: " + e.getMessage());

            e.printStackTrace();
        }
    }
}