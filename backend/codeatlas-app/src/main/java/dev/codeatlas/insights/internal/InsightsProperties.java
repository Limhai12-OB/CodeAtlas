package dev.codeatlas.insights.internal;

import org.springframework.boot.context.properties.ConfigurationProperties;

/**
 * Thresholds of the issue rules (documented on the Issues page with every result).
 *
 * @param cacheSnapshots       snapshots whose issues are kept in memory
 * @param godClassLines        a class this long is a god-class candidate when it also has godClassMethods methods
 * @param godClassMethods      see godClassLines
 * @param godClassLinesAlone   a class this long is a candidate whatever its method count
 * @param godClassMethodsAlone a class with this many methods is a candidate whatever its length
 * @param fanOut               a type depending on this many other types has high (efferent) coupling
 * @param fanIn                a type used by this many other types is reported as widely used (informational)
 * @param maxIssuesPerType     most issues of one type kept (the most severe first)
 * @param evidencePerStep      code relationships shown per dependency step of an issue
 */
@ConfigurationProperties(prefix = "codeatlas.insights")
record InsightsProperties(int cacheSnapshots, int godClassLines, int godClassMethods, int godClassLinesAlone,
        int godClassMethodsAlone, int fanOut, int fanIn, int maxIssuesPerType, int evidencePerStep) {
}
