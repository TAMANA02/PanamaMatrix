/*
This is a test code to get a conceptual and implementational view of the off heap memory allocation
the project panama in java gives set of iinterfaces, classes and  methods to work with off-heap memory allocation
as the actual memory allocation happensin native memory, not in JVM's heap, there is no need of creating object of each instance thereby removing load on CPU for GC's working to clear the unused or completed old instances
*/




import java.lang.foreign.Arena;


import java.lang.foreign.MemorySegment;
import java.io.IOException;
import java.lang.foreign.ValueLayout;
import java.sql.SQLOutput;

public class MemoryAllocation {
    private static final long TWO_GB_BYTES=2L*1024L*1024L*1024L;
    private static final long CACHE_LINE_ALIGNMENT=64L;
    public static void main(String[] args) throws IOException {
        long pid=ProcessHandle.current().pid();
        System.out.println("== Off-heap allocationcheck(PID:"+pid+"===");
        printJvmHeapStats("1. Before Off-Heap Allocation");

        //arena.ofConfined reserves natove ram outside the heap
        try(Arena arena=Arena.ofConfined()){

            MemorySegment offHeapBlock=arena.allocate(TWO_GB_BYTES, CACHE_LINE_ALIGNMENT);
            long floatCapacity=offHeapBlock.byteSize()/ValueLayout.JAVA_FLOAT.byteSize();
            //creates the memory blocks

            //write one float per 4KB OS page so the OS commits physical RAM
            for (long i=0;i<floatCapacity;i++){
                offHeapBlock.setAtIndex(ValueLayout.JAVA_FLOAT,i,(float)i*0.5f);
            }

            //write and verify forst and last valid float slot
            offHeapBlock.setAtIndex(ValueLayout.JAVA_FLOAT,0,(float)pid*0.5f);
            offHeapBlock.setAtIndex(ValueLayout.JAVA_FLOAT,floatCapacity-1,999.75f);

            float firstValue=offHeapBlock.getAtIndex(ValueLayout.JAVA_FLOAT,0);
            float lastValue=offHeapBlock.getAtIndex(ValueLayout.JAVA_FLOAT,floatCapacity-1);

            System.out.printf("%n[OFF-heao active] NAtive address:0x%X%n",offHeapBlock.address());
            System.out.printf("[Off-heap active] Allocated Size: %2f GB (%d floats)%n",offHeapBlock.byteSize()/(1024.0*1024.0*1024.0),floatCapacity);
            System.out.printf("[Off-Heap Active] Verified Values: index[0]=%.2f, index[last]=%.2f%n",
                    firstValue, lastValue);
            printJvmHeapStats("2. While 2GB Off-Heap Is Allocated");
            System.out.println("\nCheck OS Task Manager / 'jcmd " + pid + " VM.native_memory' now.");
            System.out.print("Press ENTER to close Arena and return 2GB to the OS...");
            System.in.read();
        }
        printJvmHeapStats("3. Immediately after Arena closed");
        System.out.println("\n Check OS memory again: 2GB has been released without GC");



    }
    private static void printJvmHeapStats(String stage) {
        Runtime rt = Runtime.getRuntime();
        long usedHeapMB = (rt.totalMemory() - rt.freeMemory()) / (1024 * 1024);
        long maxHeapMB  = rt.maxMemory() / (1024 * 1024);
        System.out.printf("%n[%s] JVM Heap Used: %d MB (Max Heap Cap: %d MB)%n",
                stage, usedHeapMB, maxHeapMB);
    }
}
