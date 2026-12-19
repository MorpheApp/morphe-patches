package app.morphe.extension.shared.spoof.js.nsigsolver.runtime;

import java.util.List;

@SuppressWarnings("unused")
public class SolverOutput {
    private String type;
    private String error;
    private String preprocessed_player;
    private List<ResponseData> responses;

    public String getType() {
        return type;
    }

    public String getError() {
        return error;
    }

    public String getPreprocessedPlayer() {
        return preprocessed_player;
    }

    public List<ResponseData> getResponses() {
        return responses;
    }
}