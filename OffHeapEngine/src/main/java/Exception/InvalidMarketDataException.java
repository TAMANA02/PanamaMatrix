package Exception;

public class InvalidMarketDataException extends IllegalArgumentException {
    public InvalidMarketDataException(String message) {
        super(message);
    }

}
