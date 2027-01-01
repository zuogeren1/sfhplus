package cn.net.rms.confluxmap.api;

/**
 * conflux-map 监听/取样源登记句柄（编译期桩，不参与打包）；{@code close()} 幂等。
 */
public final class EventRegistration implements AutoCloseable {

    public static EventRegistration of(Runnable unregister) {
        return new EventRegistration();
    }

    private EventRegistration() {}

    @Override
    public synchronized void close() {}
}
