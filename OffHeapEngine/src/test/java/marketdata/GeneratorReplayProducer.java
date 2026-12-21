
package marketdata;

import storage.numeric.StoredMarketData;
import validation.DummyMarketDataGenerator;

/** Publishes generated ticks through the Disruptor pipeline. */
public final class GeneratorReplayProducer {

    private GeneratorReplayProducer() {
    }

    public static void replay(
            TickIngestionPipeline pipeline,
            long firstSequence,
            long count) {

        for (long i = 0; i < count; i++) {
            StoredMarketData data =
                    DummyMarketDataGenerator.create(firstSequence + i);

            pipeline.publish(
                    data.timestamp(),
                    data.bid(),
                    data.ask(),
                    data.bidQty(),
                    data.askQty()
            );
        }
    }
}
