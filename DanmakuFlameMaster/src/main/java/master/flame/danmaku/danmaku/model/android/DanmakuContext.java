package master.flame.danmaku.danmaku.model.android;

/**
 * Per-view frame-driver options, compatible with the legacy 0.3.6 API.
 *
 * <p>The old {@link DanmakuGlobalConfig#DEFAULT} continues to own visual/filter settings.
 * This first compatible API step makes frame scheduling an instance-level choice; the
 * remaining visual/filter settings can migrate here without breaking existing callers.</p>
 */
public final class DanmakuContext {

    /** Choreographer vsync-driven rendering (API 16+). */
    public static final byte UPDATE_METHOD_CHOREOGRAPHER = 0;
    /** Dedicated DFM update thread. */
    public static final byte UPDATE_METHOD_NEW_THREAD = 1;
    /** DrawHandler message-driven update loop. */
    public static final byte UPDATE_METHOD_HANDLER = 2;
    /** Preserve the legacy CPU-count heuristic; use vsync only on high-refresh displays. */
    public static final byte UPDATE_METHOD_AUTO = 3;

    private final byte mUpdateMethod;
    private final boolean mRefreshRateAware;

    /** Creates the modern default: Choreographer on API 16+, legacy-compatible fallback below. */
    public static DanmakuContext create() {
        return new Builder().setUpdateMethod(UPDATE_METHOD_CHOREOGRAPHER).build();
    }

    /** Legacy-compatible defaults used by the original prepare(parser) API. */
    public static DanmakuContext legacy() {
        return new Builder().setUpdateMethod(UPDATE_METHOD_AUTO).build();
    }

    private DanmakuContext(byte updateMethod, boolean refreshRateAware) {
        mUpdateMethod = updateMethod;
        mRefreshRateAware = refreshRateAware;
    }

    public byte getUpdateMethod() {
        return mUpdateMethod;
    }

    public boolean isRefreshRateAware() {
        return mRefreshRateAware;
    }

    public static final class Builder {
        private byte mUpdateMethod = UPDATE_METHOD_CHOREOGRAPHER;
        private boolean mRefreshRateAware = true;

        public Builder setUpdateMethod(byte updateMethod) {
            if (updateMethod < UPDATE_METHOD_CHOREOGRAPHER || updateMethod > UPDATE_METHOD_AUTO) {
                throw new IllegalArgumentException("Unknown danmaku update method: " + updateMethod);
            }
            mUpdateMethod = updateMethod;
            return this;
        }

        /** Enables display-refresh-rate based frame-step selection above 60Hz. */
        public Builder setRefreshRateAware(boolean enabled) {
            mRefreshRateAware = enabled;
            return this;
        }

        public DanmakuContext build() {
            return new DanmakuContext(mUpdateMethod, mRefreshRateAware);
        }
    }
}
