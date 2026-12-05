package dev.fosse.civics.platform;

import java.util.IdentityHashMap;
import java.util.List;
import java.util.Map;
import java.util.logging.Level;
import java.util.logging.Logger;
import org.bukkit.plugin.Plugin;
import org.bukkit.scheduler.BukkitTask;

/**
 * One main-thread task every 20 ticks that runs each {@link Job} every {@code everySeconds} runs. A job that throws
 * never stops the task or the other jobs: it is logged once per distinct failure and backs off (1 s, doubling up to
 * {@link #MAX_BACKOFF_SECONDS}) until it succeeds again.
 */
public final class Ticker {
    /** A named piece of work run every {@code everySeconds} seconds (counted in 20-tick steps). */
    public record Job(String name, int everySeconds, Runnable work) {
        public Job {
            if (everySeconds < 1) {
                throw new IllegalArgumentException("everySeconds must be at least 1");
            }
        }
    }

    static final long MAX_BACKOFF_SECONDS = 60;

    /** Failure state of one job: the last failure logged, the current back-off and when it may run again. */
    private static final class Failing {
        String lastLogged;
        long backoff;
        long notBefore;
    }

    private final Plugin plugin;
    private final Logger log;
    private final List<Job> jobs;
    private final Map<Job, Failing> failing = new IdentityHashMap<>();
    private BukkitTask task;
    private long seconds;

    public Ticker(Plugin plugin, Logger log, List<Job> jobs) {
        this.plugin = plugin;
        this.log = log;
        this.jobs = List.copyOf(jobs);
    }

    public void start() {
        if (task == null) {
            task = plugin.getServer().getScheduler().runTaskTimer(plugin, this::second, 20L, 20L);
        }
    }

    public void stop() {
        if (task != null) {
            task.cancel();
            task = null;
        }
    }

    private void second() {
        seconds++;
        for (Job job : jobs) {
            Failing f = failing.get(job);
            if (f != null ? seconds < f.notBefore : seconds % job.everySeconds() != 0) {
                continue;
            }
            try {
                job.work().run();
                if (f != null) {
                    failing.remove(job);
                    log.info("Civics job '" + job.name() + "' runs normally again");
                }
            } catch (RuntimeException e) {
                if (f == null) {
                    f = new Failing();
                    failing.put(job, f);
                }
                f.backoff = f.backoff == 0 ? 1 : Math.min(f.backoff * 2, MAX_BACKOFF_SECONDS);
                f.notBefore = seconds + Math.max(f.backoff, job.everySeconds());
                String what = String.valueOf(e);
                if (!what.equals(f.lastLogged)) {
                    f.lastLogged = what;
                    log.log(Level.SEVERE, "Civics job '" + job.name() + "' failed; it is retried with a growing delay"
                        + " (up to " + MAX_BACKOFF_SECONDS + " s) and this failure is not logged again", e);
                }
            }
        }
    }
}
