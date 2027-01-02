# PanamaMatrix • Module 2 • SIMD Math Engine

This Maven project prices European calls and puts with no dividends. It computes Delta, Gamma, Vega and Theta for every row. Each 256-bit vector holds eight 32-bit floats. A mask protects the last partial vector.

## 1. Set up the project on your own branch

1. Check out your personal branch in Eclipse. Keep your existing clone.
2. Extract this archive directly into the empty `SimdMathEngine` folder under the clone. On Windows, the destination can be `D:\Git\PanamaMatrix\SimdMathEngine`. The POM should be directly inside this folder. If you have local work in the folder already, compare the files before copying.
3. Locate the team's `OffHeapEngine` Maven project. If your branch does not contain Module 1, extract the team's main-branch ZIP to a separate location outside the clone. Use the `OffHeapEngine` directory containing its own `pom.xml` and `src/main/java/processing/vector/ProcessedData.java`.
4. Install Module 1 locally as described below. Only the new Module 2 folder needs to be staged for this contribution.

## 2. Import and build in Eclipse

1. Open **Window → Preferences → Java → Installed JREs**. Select the full JDK 25 installation. To add it, choose **Add → Standard VM → Directory**, select the JDK folder containing `bin/javac.exe`, then **Finish → Apply and Close**. Use an Eclipse release with Java 25 support.
2. Choose **File → Import → Maven → Existing Maven Projects**. Browse to `OffHeapEngine`, select its POM and finish. Skip the import if it is already open in this workspace.
3. Right-click **OffHeapEngine → Run As → Maven build...**. In **Goals**, type `clean install`. On the **JRE** tab choose JDK 25. Click **Run**. Wait for **BUILD SUCCESS**. This puts `com.learn:OffHeapEngine:1.0-SNAPSHOT` in your local Maven repository.
4. Repeat the import for `SimdMathEngine`. If Eclipse still shows an unresolved dependency, right-click the project → **Maven → Update Project** or press **Alt+F5**.
5. Right-click **SimdMathEngine → Run As → Maven build...**. Enter `clean test` in **Goals**, choose JDK 25 and run. Expect **22 tests, 0 failures, 0 errors**.

The parent repository in the supplied snapshot has no root POM. Run each Maven build in the corresponding project. The duplicate compiler plugin in Module 1 can cause a warning with Maven 3.9.11. That version built the supplied module successfully.

## 3. Run the demo

Open **Run → Run Configurations → Java Application → Module2Demo**. The shared configuration in this folder sets the main class and the VM argument. If Eclipse does not list it, double-click **Java Application** to create a launch and enter these values.

| Setting | Value |
| --- | --- |
| Main → Project | `SimdMathEngine` |
| Main → Main class | `com.panamatrix.math.simd.Module2Demo` |
| JRE | JDK 25 |
| Arguments → VM arguments | `--add-modules jdk.incubator.vector` |
| Arguments → Program arguments | `10` for a small run, then `100003` for timing |

Select **Apply → Run**. The incubator warning is expected. The first row uses spot 100, strike 100, volatility 0.20, rate 0.05 and one year. The call price should be about 10.4506 and the put about 5.5735.

- With 10 rows, look for one full vector, two tail rows and a PASS message.
- With 100000 rows, the vector loop has no tail.
- With 100003 rows, look for 12500 full vectors, three tail rows, PASS, both timings and speedup.

If a vector import is red, check **Project → Properties → Java Build Path → Module Dependencies → Add System Module** and select `jdk.incubator.vector` for the affected project. Apply and clean the project. A runtime error naming `FloatVector` usually means the VM argument is missing or the wrong launch is selected.

## 4. Commit and push in Eclipse

1. Open **Window → Show View → Other → Git → Git Staging**. Select the PanamaMatrix repository. Confirm the active branch is your personal branch.
2. Review the diff. Drag only `SimdMathEngine` source files, the POM, the launch file, the project’s `.gitignore` and this README into **Staged Changes**. Leave out ZIPs, `target`, `.settings`, `.project`, `.classpath` and credentials.
3. Enter a message such as `Implement SIMD Black-Scholes pricing, Greeks and scalar checks`. Click **Commit**.
4. If your branch tracks its own same-named branch on origin, select **Team → Push to Upstream**. For a first push, choose **Team → Remote → Push...**, select `origin`, select your branch under **Source ref**, and use `refs/heads/your-branch-name` as **Destination ref**. Replace the name with your actual branch. Click **Add Spec**, review the mapping, leave force update off, and finish. Some versions also offer **Push Branch...** on the local branch.
5. On GitHub, choose your branch in the branch dropdown. Verify the latest commit and open `SimdMathEngine/src/main/java`. Pushing to your branch leaves `main` unchanged. The team lead handles any later merge.

## How the code connects to Module 1

| Class | What to read first |
| --- | --- |
| `Module2Demo` | Creates repeatable sample quotes. Calls Module 1's storage, batch reader and midpoint processor. Checks all results and times both kernels. |
| `OptionBatch` | Takes five equal-length float columns. Maps `ProcessedData.midPrices()` to spot only for underlying quotes. |
| `SimdBlackScholes` | Uses `FloatVector.SPECIES_256`, byte offsets, vector log and exp, masked tail loads and stores. |
| `ScalarBlackScholes` | Copies those exact inputs to float arrays. Uses double intermediates and stores float outputs. |
| `PricingResults` | Exposes read-only output columns for a report, indexed by the original sequence. |
| `SimdBlackScholesTest` | Exercises reference prices, finite-difference Greeks, put-call parity, tail lengths, wrapped storage, expiry, zero volatility, invalid inputs and arena lifetime. |

Module 1 supplies bid and ask data, timestamps and quantities. The current midpoint processor computes mid-prices and spreads. Strike, volatility, rate and maturity must come from the option contract and market data providers. The demo generates these four columns for testing. An option's own bid/ask midpoint cannot substitute for the underlying spot.

Example usage with a processed batch and four matching segments already in scope

```java
OptionBatch batch = OptionBatch.fromMidPrices(processed, strikes, volatility, rates, years);
try (Arena arena = Arena.ofConfined()) {
    PricingResults results = new PricingResults(arena, batch);
    SimdBlackScholes.price(batch, results);
    float firstCall = results.at(PricingResults.Field.CALL_PRICE, 0);
    MemorySegment deltas = results.view(PricingResults.Field.CALL_DELTA);
    // Read or copy results before closing the arena.
}
```

Keep the input memory alive and stable during pricing. The example uses one thread. For a circular buffer, process the actual count returned by `readContiguousBatch`. Advance by that count, supply the matching contract slice, and request the next batch after wraparound. Shared arenas still require coordination with writers.

### Model and measurements

- Rates and volatility use annual decimals. Maturity is in years. Vega is per full unit of volatility, so divide by 100 for a one-percentage-point change. Theta is annual. Gamma and Vega are shared by calls and puts.
- At expiry the engine reports intrinsic value, zero Gamma, Vega and Theta, with call Delta 0.5 at the strike. For zero volatility it uses discounted intrinsic value. At the deterministic kink, Gamma is reported as zero by convention and Vega uses the right-hand limit. Inputs must be finite, with positive spot and strike and nonnegative volatility and maturity.
- Both implementations use the Abramowitz–Stegun 26.2.17 approximation for the standard normal CDF. The independent test uses numerical integration and bump-and-reprice calculations. The demo compares each field with absolute tolerance 0.000005 for Delta and Gamma or 0.0001 otherwise, plus 0.00005 times the magnitude of the reference.
- For 10000 rows or more, the demo warms up both pricing kernels 50 times, alternates timing order and reports the median of 21 runs. Speedup equals scalar time divided by SIMD time. The comparison includes different arithmetic precision and storage layouts. Input generation, copies, allocation, checks and reporting are outside the measured sections. CPU, JVM and system load affect the result. The project target of 4–8× needs measurement on the review machine.

### Optional terminal verification on Windows

Run these commands from inside `SimdMathEngine` after installing Module 1 through Eclipse or Maven. Use the same local Maven repository and JDK 25 for both projects.

```powershell
mvn clean test
$module1 = Join-Path $HOME '.m2\repository\com\learn\OffHeapEngine\1.0-SNAPSHOT\OffHeapEngine-1.0-SNAPSHOT.jar'
java --add-modules jdk.incubator.vector -cp "target/classes;$module1" com.panamatrix.math.simd.Module2Demo 100003
```

### References

- [JDK 25 FloatVector API](https://docs.oracle.com/en/java/javase/25/docs/api/jdk.incubator.vector/jdk/incubator/vector/FloatVector.html)
- [Eclipse Git user guide](https://help.eclipse.org/latest/topic/org.eclipse.egit.doc/help/EGit/User_Guide/Tasks.html)
- [Eclipse Java build path](https://help.eclipse.org/latest/topic/org.eclipse.jdt.doc.user/reference/ref-properties-build-path.htm)
- [Columbia University, The Black-Scholes Model](https://www.columbia.edu/~mh2078/FoundationsFE/BlackScholes.pdf)
