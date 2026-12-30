package com.engineeringwithspringboot.uber.matching.workflow;

import com.engineeringwithspringboot.uber.matching.step.Candidate;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.List;
import java.util.TreeSet;

/**
 * Riders and drivers paired so that as many riders as possible get one, and all drivers together drive the least to
 * their pickups. The Hungarian algorithm: riders are added one at a time, and each addition may move earlier riders to
 * other drivers along the cheapest chain of swaps. No clock and no randomness, so a workflow may call it.
 */
public final class Pairing {

    /** What leaving a rider without a driver costs: more than any chain of longer ways. */
    private static final double NOBODY = 1e9;

    private Pairing() {
    }

    /** For each rider the chosen driver, or null. */
    public static List<String> choose(List<List<Candidate>> riders) {
        var drivers = new ArrayList<>(new TreeSet<>(riders.stream().flatMap(List::stream).map(Candidate::driverId).toList()));
        int n = riders.size();
        int m = drivers.size() + n;                       // the last n columns: "nobody", one for each rider
        var cost = new double[n + 1][m + 1];
        for (int i = 1; i <= n; i++) {
            Arrays.fill(cost[i], NOBODY);
            for (var candidate : riders.get(i - 1)) {
                cost[i][drivers.indexOf(candidate.driverId()) + 1] = candidate.metres();
            }
        }
        var riderPrice = new double[n + 1];
        var driverPrice = new double[m + 1];
        var riderOf = new int[m + 1];                     // by driver; 0: free
        for (int rider = 1; rider <= n; rider++) {
            var cheapest = new double[m + 1];
            var cameFrom = new int[m + 1];
            var done = new boolean[m + 1];
            Arrays.fill(cheapest, Double.MAX_VALUE);
            riderOf[0] = rider;
            int driver = 0;
            do {
                done[driver] = true;
                int moving = riderOf[driver];
                int next = 0;
                double step = Double.MAX_VALUE;
                for (int j = 1; j <= m; j++) {
                    if (done[j]) {
                        continue;
                    }
                    double price = cost[moving][j] - riderPrice[moving] - driverPrice[j];
                    if (price < cheapest[j]) {
                        cheapest[j] = price;
                        cameFrom[j] = driver;
                    }
                    if (cheapest[j] < step) {
                        step = cheapest[j];
                        next = j;
                    }
                }
                for (int j = 0; j <= m; j++) {
                    if (done[j]) {
                        riderPrice[riderOf[j]] += step;
                        driverPrice[j] -= step;
                    } else {
                        cheapest[j] -= step;
                    }
                }
                driver = next;
            } while (riderOf[driver] != 0);
            while (driver != 0) {                         // hand the drivers on along the chain
                riderOf[driver] = riderOf[cameFrom[driver]];
                driver = cameFrom[driver];
            }
        }
        var chosen = new String[n];
        for (int j = 1; j <= drivers.size(); j++) {
            int rider = riderOf[j];
            if (rider != 0 && cost[rider][j] < NOBODY) {
                chosen[rider - 1] = drivers.get(j - 1);
            }
        }
        return Arrays.asList(chosen);
    }
}
