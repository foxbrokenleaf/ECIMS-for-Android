package org.fbl.ecims.util;

import android.os.Handler;
import android.os.Looper;

import org.fbl.ecims.api.ApiException;

import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;
import java.util.concurrent.ThreadFactory;

/**
 * 极简后台任务调度：IO 线程执行，结果回主线程。
 * 没有引入 RxJava / coroutines，保持依赖最小。
 */
public final class Tasks {

    private static final ExecutorService POOL = Executors.newFixedThreadPool(4, new ThreadFactory() {
        @Override
        public Thread newThread(Runnable runnable) {
            Thread thread = new Thread(runnable, "ecims-io");
            thread.setDaemon(true);
            return thread;
        }
    });

    private static final Handler MAIN = new Handler(Looper.getMainLooper());

    private Tasks() {
    }

    public interface Work<T> {
        T run() throws Exception;
    }

    public interface Callback<T> {
        void onSuccess(T value);

        void onError(ApiException error);
    }

    public static <T> void run(final Work<T> work, final Callback<T> callback) {
        POOL.execute(new Runnable() {
            @Override
            public void run() {
                try {
                    final T value = work.run();
                    MAIN.post(new Runnable() {
                        @Override
                        public void run() {
                            callback.onSuccess(value);
                        }
                    });
                } catch (final ApiException error) {
                    MAIN.post(new Runnable() {
                        @Override
                        public void run() {
                            callback.onError(error);
                        }
                    });
                } catch (final Exception error) {
                    final ApiException wrapped = ApiException.unexpected(error);
                    MAIN.post(new Runnable() {
                        @Override
                        public void run() {
                            callback.onError(wrapped);
                        }
                    });
                }
            }
        });
    }
}
