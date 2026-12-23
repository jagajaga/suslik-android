// SPDX-License-Identifier: GPL-3.0-or-later
// Runs one shard of the :sus engine's JUnit tests (scripts/engine-tests.sh starts the shards side by side).
//
//   java EngineTestShard I N Class...
//
// Every test method of the given classes, in class order then the class's own order, is dealt round-robin to N
// shards; this JVM runs shard I (1-based), each class's share as one request (its @BeforeClass/@AfterClass and
// rules as usual). Most of the suite's time is waiting (engine round trips, settle windows), so the long classes
// split over the shards instead of one class holding the run. Prints failures as JUnitCore does; exit 1 on any.
import org.junit.runner.Description;
import org.junit.runner.JUnitCore;
import org.junit.runner.Request;
import org.junit.runner.Result;
import org.junit.runner.manipulation.Filter;
import org.junit.runner.notification.Failure;

import java.util.ArrayList;
import java.util.HashSet;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Set;

public class EngineTestShard {
  public static void main (String[] args) throws Exception {
    int shard = Integer.parseInt(args[0]), count = Integer.parseInt(args[1]);
    if (count < 1 || shard < 1 || shard > count) throw new IllegalArgumentException("shard " + shard + " of " + count);
    Map<Class<?>, Set<Description>> mine = new LinkedHashMap<>();
    int index = 0;
    for (int i = 2; i < args.length; i++) {
      Class<?> c = Class.forName(args[i]);
      List<Description> leaves = new ArrayList<>();
      collect(Request.aClass(c).getRunner().getDescription(), leaves);
      // The backup sign-in tests both bind rclone's fixed callback port 53682.
      // Keep them in one JVM so a test never simulates another app holding the port
      // while its sibling is checking that the port is free.
      boolean together = c.getName().equals("me.jagajaga.suslik.core.BackupCopiesTest");
      int classShard = index % count;
      for (Description d : leaves) {
        int assigned = together ? classShard : index % count;
        index++;
        if (assigned == shard - 1) mine.computeIfAbsent(c, k -> new HashSet<>()).add(d);
      }
    }
    JUnitCore core = new JUnitCore();
    int run = 0, ignored = 0;
    List<Failure> failures = new ArrayList<>();
    long start = System.nanoTime();
    for (Map.Entry<Class<?>, Set<Description>> e : mine.entrySet()) {
      Set<Description> tests = e.getValue();
      Result r = core.run(Request.aClass(e.getKey()).filterWith(new Filter() {
        @Override public boolean shouldRun (Description d) {
          if (d.isTest()) return tests.contains(d);
          for (Description child : d.getChildren()) if (shouldRun(child)) return true;
          return false;
        }
        @Override public String describe () {
          return "shard " + shard + "/" + count;
        }
      }));
      run += r.getRunCount();
      ignored += r.getIgnoreCount();
      failures.addAll(r.getFailures());
    }
    System.out.printf("shard %d/%d: %d tests, %d ignored, %d failed, %.1fs%n", shard, count, run, ignored, failures.size(), (System.nanoTime() - start) / 1e9);
    int n = 0;
    for (Failure f : failures) {
      System.out.println(++n + ") " + f.getTestHeader());
      System.out.print(f.getTrace());
    }
    System.exit(failures.isEmpty() ? 0 : 1);
  }

  private static void collect (Description d, List<Description> out) {
    if (d.isTest()) out.add(d);
    else for (Description child : d.getChildren()) collect(child, out);
  }
}
