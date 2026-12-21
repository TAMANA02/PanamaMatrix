package marketdata;

import storage.numeric.StoredMarketData;

public final class GeneratorReplayProducer {

    private GeneratorReplayProducer() {
    }

    public static void replay(TickIngestionPipeline pipeline,
                              long firstSequence,
                              long count) {

        for (long i = 0; i < count; i++) {
            StoredMarketData data =
                    ReferenceTickFactory.create(firstSequence + i);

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