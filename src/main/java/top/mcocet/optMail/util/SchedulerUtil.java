package top.mcocet.optMail.util;

import org.bukkit.Bukkit;
import org.bukkit.entity.Entity;
import org.bukkit.plugin.Plugin;
import org.bukkit.scheduler.BukkitTask;

import java.lang.reflect.InvocationTargetException;
import java.lang.reflect.Method;
import java.util.Locale;
import java.util.function.Consumer;

/**
 * 区域化调度兼容层：
 * 通过反射调用 Folia / Paper 新调度器接口，避免编译期依赖 threadedregions 包导致旧版 Paper 无法加载类。
 * 在 Folia 上使用 GlobalRegionScheduler 与 EntityScheduler；在传统 Paper/Spigot 上回退 Bukkit.getScheduler()。
 */
public final class SchedulerUtil {

    private static final boolean FOLIA = detectFolia();
    private static final boolean REGION_API_AVAILABLE;

    private static Object globalScheduler;
    private static Method globalRun;
    private static Method globalRunDelayed;
    private static Method globalRunAtFixedRate;

    private static Method entityGetScheduler;
    private static Method entityRun;
    private static Method entityRunDelayed;

    private static Method scheduledTaskCancel;
    private static Method scheduledTaskIsCancelled;

    private static volatile boolean errorLogged = false;

    static {
        boolean available = false;
        if (FOLIA) {
            try {
                Class<?> globalClass = Class.forName("io.papermc.paper.threadedregions.scheduler.GlobalRegionScheduler");
                Class<?> entitySchedulerClass = Class.forName("io.papermc.paper.threadedregions.scheduler.EntityScheduler");
                Class<?> scheduledTaskClass = Class.forName("io.papermc.paper.threadedregions.scheduler.ScheduledTask");

                Method getGlobal = Bukkit.class.getMethod("getGlobalRegionScheduler");
                globalScheduler = getGlobal.invoke(null);
                globalRun = globalClass.getMethod("run", Plugin.class, Consumer.class);
                globalRunDelayed = globalClass.getMethod("runDelayed", Plugin.class, Consumer.class, long.class);
                globalRunAtFixedRate = globalClass.getMethod("runAtFixedRate", Plugin.class, Consumer.class, long.class, long.class);

                entityGetScheduler = Entity.class.getMethod("getScheduler");
                entityRun = entitySchedulerClass.getMethod("run", Plugin.class, Consumer.class, Runnable.class);
                entityRunDelayed = entitySchedulerClass.getMethod(
                        "runDelayed", Plugin.class, Consumer.class, Runnable.class, long.class);

                scheduledTaskCancel = scheduledTaskClass.getMethod("cancel");
                scheduledTaskIsCancelled = scheduledTaskClass.getMethod("isCancelled");
                available = globalScheduler != null;
            } catch (ReflectiveOperationException | RuntimeException ex) {
                logError("初始化 Folia 调度器反射句柄失败", ex);
            }
        }
        REGION_API_AVAILABLE = available;
    }

    private SchedulerUtil() {
    }

    public static boolean isFolia() {
        return FOLIA;
    }

    /**
     * 在全局区域线程执行一次任务。
     */
    public static TaskHandle runGlobal(Plugin plugin, Runnable task) {
        if (useRegionApi()) {
            try {
                Object scheduled = globalRun.invoke(globalScheduler, plugin, wrapConsumer(task));
                return scheduled != null ? new TaskHandle(scheduled) : TaskHandle.EMPTY;
            } catch (ReflectiveOperationException | RuntimeException ex) {
                return fallbackGlobalError(plugin, task, ex);
            }
        }
        return new TaskHandle(Bukkit.getScheduler().runTask(plugin, task));
    }

    /**
     * 在全局区域线程延迟执行一次任务。
     */
    public static TaskHandle runGlobalDelayed(Plugin plugin, Runnable task, long delayTicks) {
        if (useRegionApi()) {
            try {
                Object scheduled = globalRunDelayed.invoke(globalScheduler, plugin, wrapConsumer(task), Math.max(1L, delayTicks));
                return scheduled != null ? new TaskHandle(scheduled) : TaskHandle.EMPTY;
            } catch (ReflectiveOperationException | RuntimeException ex) {
                return fallbackGlobalError(plugin, task, ex);
            }
        }
        return new TaskHandle(Bukkit.getScheduler().runTaskLater(plugin, task, Math.max(0L, delayTicks)));
    }

    /**
     * 在全局区域线程按固定周期执行任务。
     */
    public static TaskHandle runGlobalTimer(Plugin plugin, Runnable task, long delayTicks, long periodTicks) {
        if (useRegionApi()) {
            try {
                Object scheduled = globalRunAtFixedRate.invoke(globalScheduler, plugin, wrapConsumer(task),
                        Math.max(1L, delayTicks), Math.max(1L, periodTicks));
                return new TaskHandle(scheduled);
            } catch (ReflectiveOperationException | RuntimeException ex) {
                logError("全局周期任务调度失败", ex);
                throw new IllegalStateException("无法调度全局周期任务", ex);
            }
        }
        return new TaskHandle(Bukkit.getScheduler().runTaskTimer(plugin, task, delayTicks, periodTicks));
    }

    /**
     * 在指定实体所属的区域线程执行一次任务（实体已移除时执行 retired 回调中的空操作，即直接放弃）。
     */
    public static TaskHandle runEntity(Plugin plugin, Entity entity, Runnable task) {
        if (useRegionApi()) {
            try {
                Object scheduler = entityGetScheduler.invoke(entity);
                if (scheduler != null) {
                    Object scheduled = entityRun.invoke(scheduler, plugin, wrapConsumer(task), (Runnable) () -> { });
                    return scheduled != null ? new TaskHandle(scheduled) : TaskHandle.EMPTY;
                }
                return TaskHandle.EMPTY;
            } catch (ReflectiveOperationException | RuntimeException ex) {
                logError("实体任务调度失败", ex);
                return TaskHandle.EMPTY;
            }
        }
        return new TaskHandle(Bukkit.getScheduler().runTask(plugin, task));
    }

    /**
     * 在指定实体所属的区域线程延迟执行一次任务。
     */
    public static TaskHandle runEntityDelayed(Plugin plugin, Entity entity, Runnable task, long delayTicks) {
        if (useRegionApi()) {
            try {
                Object scheduler = entityGetScheduler.invoke(entity);
                if (scheduler != null) {
                    Object scheduled = entityRunDelayed.invoke(scheduler, plugin, wrapConsumer(task),
                            (Runnable) () -> { }, Math.max(1L, delayTicks));
                    return scheduled != null ? new TaskHandle(scheduled) : TaskHandle.EMPTY;
                }
                return TaskHandle.EMPTY;
            } catch (ReflectiveOperationException | RuntimeException ex) {
                logError("实体延迟任务调度失败", ex);
                return TaskHandle.EMPTY;
            }
        }
        return new TaskHandle(Bukkit.getScheduler().runTaskLater(plugin, task, Math.max(0L, delayTicks)));
    }

    private static boolean useRegionApi() {
        return FOLIA && REGION_API_AVAILABLE;
    }

    private static Consumer<Object> wrapConsumer(Runnable task) {
        return ignored -> task.run();
    }

    private static TaskHandle fallbackGlobalError(Plugin plugin, Runnable task, Exception ex) {
        logError("全局任务反射调度失败", ex);
        try {
            return new TaskHandle(Bukkit.getScheduler().runTask(plugin, task));
        } catch (RuntimeException fallbackError) {
            throw new IllegalStateException("无法调度全局任务", ex);
        }
    }

    private static boolean detectFolia() {
        try {
            Class.forName("io.papermc.paper.threadedregions.RegionizedServer", false, SchedulerUtil.class.getClassLoader());
            return true;
        } catch (ClassNotFoundException ignored) {
            // 继续通过服务端主类名判断
        } catch (LinkageError ignored) {
            return true;
        }
        try {
            String serverName = Bukkit.getServer() != null ? Bukkit.getServer().getClass().getName() : "";
            return serverName.toLowerCase(Locale.ROOT).contains("folia");
        } catch (RuntimeException ignored) {
            return false;
        }
    }

    private static void logError(String message, Throwable ex) {
        if (errorLogged) {
            return;
        }
        errorLogged = true;
        Throwable cause = ex instanceof InvocationTargetException && ex.getCause() != null ? ex.getCause() : ex;
        Bukkit.getLogger().severe("[OptMail] " + message + ": " + cause);
        cause.printStackTrace();
    }

    /**
     * 统一包装 BukkitTask 与 Folia ScheduledTask，支持安全取消。
     */
    public static final class TaskHandle {
        private static final TaskHandle EMPTY = new TaskHandle(null);
        private final Object delegate;

        private TaskHandle(Object delegate) {
            this.delegate = delegate;
        }

        public void cancel() {
            if (delegate instanceof BukkitTask bukkitTask) {
                bukkitTask.cancel();
                return;
            }
            if (delegate != null && scheduledTaskCancel != null) {
                try {
                    scheduledTaskCancel.invoke(delegate);
                } catch (ReflectiveOperationException | RuntimeException ex) {
                    logError("取消区域任务失败", ex);
                }
            }
        }

        public boolean isCancelled() {
            if (delegate instanceof BukkitTask bukkitTask) {
                return bukkitTask.isCancelled();
            }
            if (delegate != null && scheduledTaskIsCancelled != null) {
                try {
                    Object result = scheduledTaskIsCancelled.invoke(delegate);
                    return Boolean.TRUE.equals(result);
                } catch (ReflectiveOperationException | RuntimeException ex) {
                    return false;
                }
            }
            return true;
        }
    }
}
