package dev.fosse.civics.platform;

import java.util.List;
import java.util.logging.Level;
import java.util.logging.Logger;
import org.bukkit.plugin.Plugin;
import org.bukkit.scheduler.BukkitTask;

/**
 * One main-thread task every 20 ticks that runs each {@link Job} every {@code everySeconds} runs. A job that throws is
 * logged and runs again on its next turn; it never stops the task or the other jobs.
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

    private final Plugin plugin;
    private final Logger log;
    private final List<Job> jobs;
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
            if (seconds % job.everySeconds() != 0) {
                continue;
            }
            try {
                job.work().run();
            } catch (RuntimeException e) {
                log.log(Level.SEVERE, "Civics job '" + job.name() + "' failed; it will run again", e);
            }
        }
    }
}
