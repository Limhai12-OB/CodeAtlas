package dev.codeatlas.engine.common;

/** Progress listener that is also told when a new engine stage begins (PARSE, RESOLVE, ...). */
public interface AnalysisListener extends ProgressListener {

    AnalysisListener NONE = new AnalysisListener() {
        @Override
        public void stage(String stage) {
        }

        @Override
        public void onProgress(long done, long total, String message) {
        }
    };

    void stage(String stage);
}
