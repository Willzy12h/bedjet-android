package io.github.willzy12h.nocturne.widget

import android.content.Context
import android.os.Looper
import org.robolectric.Shadows.shadowOf
import java.util.concurrent.Executor
import java.util.concurrent.Future
import java.util.concurrent.TimeUnit

/** Real Glance update scheduling with an in-memory WorkManager database, only for tests with bound widgets. */
internal class WidgetWork {
    private var widgetWorkManager: Any? = null

    fun finish() {
        val manager = widgetWorkManager ?: return
        widgetWorkManager = null
        try {
            val operation = manager.javaClass.getMethod("cancelAllWork").invoke(manager)
            val completion = operation.javaClass.getMethod("getResult").invoke(operation) as Future<*>
            completion.get(5, TimeUnit.SECONDS)
            shadowOf(Looper.getMainLooper()).idle()
        } finally {
            try {
                val database = manager.javaClass.getMethod("getWorkDatabase").invoke(manager)
                database.javaClass.getMethod("close").invoke(database)
            } finally { manager.javaClass.getMethod("setDelegate", manager.javaClass).invoke(null, null) }
        }
    }

    fun initialise(app: Context) {
        // Robolectric does not run the manifest's WorkManagerInitializer. Real clock broadcasts
        // update this bound Glance widget, so give the existing runtime an in-memory test database.
        // WorkManager is a runtime-only Glance dependency; no new compile dependency is needed.
        val executor = Executor { it.run() }
        val builder = Class.forName("androidx.work.Configuration\$Builder").getConstructor().newInstance()
        builder.javaClass.getMethod("setExecutor", Executor::class.java).invoke(builder, executor)
        builder.javaClass.getMethod("setTaskExecutor", Executor::class.java).invoke(builder, executor)
        val configuration = builder.javaClass.getMethod("build").invoke(builder)
        val tasks = Class.forName("androidx.work.impl.utils.taskexecutor.WorkManagerTaskExecutor")
            .getConstructor(Executor::class.java).newInstance(executor)
        val managerClass = Class.forName("androidx.work.impl.WorkManagerImpl")
        val manager = managerClass.getConstructor(Context::class.java, configuration.javaClass,
            Class.forName("androidx.work.impl.utils.taskexecutor.TaskExecutor"), Boolean::class.javaPrimitiveType)
            .newInstance(app, configuration, tasks, true)
        managerClass.getMethod("setDelegate", managerClass).invoke(null, manager)
        widgetWorkManager = manager
    }
}
