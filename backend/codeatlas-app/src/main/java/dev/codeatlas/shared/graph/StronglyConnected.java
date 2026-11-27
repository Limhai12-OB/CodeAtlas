package dev.codeatlas.shared.graph;

import java.util.ArrayDeque;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.HashMap;
import java.util.List;
import java.util.Map;

/** Strongly connected components and example cycles on small dense-indexed graphs (adjacency lists). */
public final class StronglyConnected {

    private StronglyConnected() {
    }

    /** Iterative Tarjan; components are returned in reverse topological order (dependencies first). */
    public static List<List<Integer>> components(int n, List<List<Integer>> adjacency) {
        int[] index = new int[n];
        int[] low = new int[n];
        boolean[] onStack = new boolean[n];
        Arrays.fill(index, -1);
        ArrayDeque<Integer> stack = new ArrayDeque<>();
        List<List<Integer>> result = new ArrayList<>();
        int counter = 0;
        int[] edgePos = new int[n];
        ArrayDeque<Integer> call = new ArrayDeque<>();
        for (int root = 0; root < n; root++) {
            if (index[root] >= 0) {
                continue;
            }
            call.push(root);
            index[root] = low[root] = counter++;
            stack.push(root);
            onStack[root] = true;
            while (!call.isEmpty()) {
                int v = call.peek();
                List<Integer> next = adjacency.get(v);
                if (edgePos[v] < next.size()) {
                    int w = next.get(edgePos[v]++);
                    if (index[w] < 0) {
                        index[w] = low[w] = counter++;
                        stack.push(w);
                        onStack[w] = true;
                        call.push(w);
                    } else if (onStack[w]) {
                        low[v] = Math.min(low[v], index[w]);
                    }
                    continue;
                }
                call.pop();
                if (!call.isEmpty()) {
                    int parent = call.peek();
                    low[parent] = Math.min(low[parent], low[v]);
                }
                if (low[v] == index[v]) {
                    List<Integer> scc = new ArrayList<>();
                    int w;
                    do {
                        w = stack.pop();
                        onStack[w] = false;
                        scc.add(w);
                    } while (w != v);
                    result.add(scc);
                }
            }
        }
        return result;
    }

    /** Shortest cycle through {@code start} staying inside its component (BFS); first unit repeated at the end. */
    public static List<Integer> shortestCycle(int start, List<List<Integer>> adjacency, int[] component) {
        Map<Integer, Integer> previous = new HashMap<>();
        ArrayDeque<Integer> queue = new ArrayDeque<>(List.of(start));
        while (!queue.isEmpty()) {
            int v = queue.poll();
            for (int w : adjacency.get(v)) {
                if (component[w] != component[start]) {
                    continue;
                }
                if (w == start) {
                    List<Integer> path = new ArrayList<>();
                    for (int x = v; x != start; x = previous.get(x)) {
                        path.add(x);
                    }
                    path.add(start);
                    java.util.Collections.reverse(path);
                    path.add(start);
                    return path;
                }
                if (!previous.containsKey(w)) {
                    previous.put(w, v);
                    queue.add(w);
                }
            }
        }
        return List.of(start);
    }
}
