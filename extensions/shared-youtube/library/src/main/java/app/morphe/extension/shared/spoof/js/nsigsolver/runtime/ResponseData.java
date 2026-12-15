package app.morphe.extension.shared.spoof.js.nsigsolver.runtime;

import java.util.Map;

@SuppressWarnings("unused")
public class ResponseData {
    private String type;
    private String error;
    private Map<String, String> data;

    public String getType() {
        return type;
    }

    public String getError() {
        return error;
    }

    public Map<String, String> getData() {
        return data;
    }
}