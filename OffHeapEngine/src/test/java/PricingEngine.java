import Exceptions.BufferFullException;
import Exceptions.InvalidMarketDataException;
import Exceptions.MemoryAllocationException;

public class PricingEngine {

    public static void main(String[] args) {

        try (TickStorage storage = new OffHeapTickStorage()) {

            storage.allocateMemory();

            storage.insertTick(
                    1733900000000L,
                    2450.50,
                    2451.00,
                    1000,
                    1200);

            storage.insertTick(
                    1733900001000L,
                    2451.00,
                    2451.50,
                    1500,
                    900);

            System.out.println(
                    "\nTotal ticks inserted: "
                            + storage.getTickCount());

            storage.readTick(0);
            storage.readTick(1);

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