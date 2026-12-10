# PanamaMatrix – Off-Heap Quantitative Pricing Engine

PanamaMatrix is a high-performance financial calculation engine developed using Java Project Panama. It focuses on efficient financial option pricing and risk analysis by using off-heap memory management through the Foreign Function & Memory (FFM) API and SIMD-based calculations through the Java Vector API.

The project aims to improve calculation performance, reduce Java Garbage Collection overhead, and process large volumes of financial data efficiently.

# Off-Heap Allocation: Use the 
MemorySegment API to allocate a massive 
2GB contiguous block of RAM outside the 
