package app.morphe.extension.music.patches.askmusic;

public final class PlaylistRequest {

    public enum MoodCurve {
        STEADY("Steady Vibe", "Keep a steady, consistent energy and mood throughout"),
        WARMUP_PEAK_COOLDOWN("Warm-up → Peak → Cool-down",
                "Start moderately, build up to a high-energy peak in the middle, and cool down smoothly at the end"),
        RAMP_UP("Ramp Up", "Start calm and gradually increase energy and tempo toward the end"),
        WIND_DOWN("Wind Down", "Start upbeat and gradually transition into calm, relaxing tracks");

        private final String label;
        private final String instruction;

        MoodCurve(String label, String instruction) {
            this.label = label;
            this.instruction = instruction;
        }

        public String getLabel() {
            return label;
        }

        public String getInstruction() {
            return instruction;
        }

        @Override
        public String toString() {
            return label;
        }
    }

    private final String prompt;
    private final int trackCount;
    private final int energyLevel;
    private final int discoveryRatio;
    private final MoodCurve moodCurve;
    private final String avoidRules;
    private final String seedTrack;

    private PlaylistRequest(Builder builder) {
        this.prompt = builder.prompt;
        this.trackCount = Math.max(5, Math.min(builder.trackCount, 30));
        this.energyLevel = Math.max(0, Math.min(builder.energyLevel, 100));
        this.discoveryRatio = Math.max(0, Math.min(builder.discoveryRatio, 100));
        this.moodCurve = builder.moodCurve;
        this.avoidRules = builder.avoidRules;
        this.seedTrack = builder.seedTrack;
    }

    public String getPrompt() { return prompt; }
    public int getTrackCount() { return trackCount; }
    public int getEnergyLevel() { return energyLevel; }
    public int getDiscoveryRatio() { return discoveryRatio; }
    public MoodCurve getMoodCurve() { return moodCurve; }
    public String getAvoidRules() { return avoidRules; }
    public String getSeedTrack() { return seedTrack; }

    public static final class Builder {
        private final String prompt;
        private int trackCount = 15;
        private int energyLevel = 50;
        private int discoveryRatio = 40;
        private MoodCurve moodCurve = MoodCurve.STEADY;
        private String avoidRules = "";
        private String seedTrack = "";

        public Builder(String prompt) {
            this.prompt = prompt == null ? "" : prompt.trim();
        }

        public Builder trackCount(int trackCount) {
            this.trackCount = trackCount;
            return this;
        }

        public Builder energyLevel(int energyLevel) {
            this.energyLevel = energyLevel;
            return this;
        }

        public Builder discoveryRatio(int discoveryRatio) {
            this.discoveryRatio = discoveryRatio;
            return this;
        }

        public Builder moodCurve(MoodCurve moodCurve) {
            if (moodCurve != null) this.moodCurve = moodCurve;
            return this;
        }

        public Builder avoidRules(String avoidRules) {
            this.avoidRules = avoidRules == null ? "" : avoidRules.trim();
            return this;
        }

        public Builder seedTrack(String seedTrack) {
            this.seedTrack = seedTrack == null ? "" : seedTrack.trim();
            return this;
        }

        public PlaylistRequest build() {
            if (prompt.isEmpty() && seedTrack.isEmpty()) {
                throw new IllegalArgumentException("Please enter a prompt or select a seed track.");
            }
            return new PlaylistRequest(this);
        }
    }
}
