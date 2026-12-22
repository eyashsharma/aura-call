package app.auracall.engine;

/** Turns sentences into sound. All calls come from the main thread. */
interface VoiceSource {
    /** Gets the sound, on any thread. */
    interface Sink {
        /** Ready to speak, or not at all when the problem is not empty. */
        void onReady(String problem);

        void onSound(String id, short[] sound, int rate);

        void onWhole(String id);

        void onFailed(String id);
    }

    void start(Sink sink);

    void say(String id, String sentence);

    /** True when sentences that wait together should come as one. */
    boolean likesLongTexts();

    /** Forgets everything that is not spoken yet. */
    void stop();

    void close();

    /** What goes on after a failure: this source in another way, another source, or null. */
    VoiceSource other();
}
