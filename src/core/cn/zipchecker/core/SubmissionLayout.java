package cn.zipchecker.core;

import cn.zipchecker.core.SubmissionManifest.Material;
import cn.zipchecker.core.SubmissionReport.Check;
import cn.zipchecker.core.SubmissionReport.Issue;
import cn.zipchecker.core.SubmissionReport.Repair;
import cn.zipchecker.core.SubmissionReport.Status;

import java.io.IOException;
import java.nio.file.Path;
import java.util.ArrayList;
import java.util.Comparator;
import java.util.LinkedHashMap;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.Set;

record SubmissionLayout(String prefix, boolean ambiguous, Check check, Issue issue) {
    private static final String TITLE = "目录层级";

    static SubmissionLayout resolve(Path archive, SubmissionManifest manifest, Set<String> entries,
                                    List<String> files, String embeddedEntry) {
        String declared = manifest.root().isEmpty() ? "" : manifest.root() + "/";
        Map<String, Set<Material>> matches = matchingPrefixes(manifest, files);
        List<String> strongest = strongestPrefixes(matches);

        String current;
        if (strongest.isEmpty()) {
            current = fallbackPrefix(archive, declared, files);
        } else if (!declared.isEmpty() && strongest.contains(declared)) {
            current = declared;
        } else if (strongest.contains("")) {
            current = "";
        } else if (strongest.size() == 1) {
            current = strongest.get(0);
        } else {
            String detail = "多个目录都包含清单中的材料，请确认外层目录并在清单写入「根目录：实际目录名」。候选："
                    + String.join("、", strongest.stream().limit(5).toList());
            return new SubmissionLayout("", true, new Check(TITLE, Status.ISSUE, detail),
                    new Issue("无法确定材料所在的外层目录", "", detail, null, "", ""));
        }

        String target = declared.isEmpty() ? outermostPrefix(current) : declared;
        if (current.equals(target)) {
            if (!declared.isEmpty()) {
                List<String> outside = otherFiles(current, files, embeddedEntry);
                if (!outside.isEmpty()) {
                    String detail = "指定外层目录之外还有 " + outside.size() + " 个文件，请核对是否放错位置。";
                    return new SubmissionLayout(current, false, new Check(TITLE, Status.WARNING, detail),
                            new Issue("有文件位于指定外层目录之外", outside.get(0), detail, null, "", ""));
                }
            }
            String detail = current.isEmpty()
                    ? "按 ZIP 根目录下的相对路径核对。"
                    : "按「" + current + "」下的相对路径核对。";
            return new SubmissionLayout(current, false, new Check(TITLE, Status.PASS, detail), null);
        }

        Repair repair = layoutRepair(current, target, entries, files, embeddedEntry);
        String detail = "当前材料位于「" + label(current) + "」，应放在「" + label(target) + "」下。";
        if (repair == null) {
            detail += "归档中还有其他目录或同名冲突，请整理后重新打包。";
        }
        return new SubmissionLayout(current, false, new Check(TITLE, Status.ISSUE, detail),
                new Issue("调整外层目录", label(target), detail, repair, "", ""));
    }

    static boolean canApply(Set<String> entries, Repair repair) {
        Set<String> paths = new LinkedHashSet<>();
        List<String> changed = new ArrayList<>();
        try {
            for (String original : entries) {
                if (repair.removals().contains(original)) {
                    continue;
                }
                String path = repair.moves().getOrDefault(original, original);
                if (!paths.add(path)) {
                    return false;
                }
                if (!path.equals(original)) {
                    SubmissionRepair.validateTarget(path, original.endsWith("/"));
                    changed.add(path);
                }
            }
            SubmissionRepair.validateCollisions(paths, Set.of(), changed);
            return true;
        } catch (IOException invalid) {
            return false;
        }
    }

    private static Map<String, Set<Material>> matchingPrefixes(SubmissionManifest manifest, List<String> files) {
        Map<String, Material> byPath = new LinkedHashMap<>();
        manifest.materials().values().forEach(material ->
                byPath.put(material.path().toLowerCase(Locale.ROOT), material));

        Set<String> locations = new LinkedHashSet<>(files);
        for (String path : files) {
            for (int slash = path.indexOf('/'); slash >= 0; slash = path.indexOf('/', slash + 1)) {
                locations.add(path.substring(0, slash + 1));
            }
        }

        Map<String, Set<Material>> matches = new LinkedHashMap<>();
        for (String path : locations) {
            for (int start = 0; start < path.length();) {
                Material material = byPath.get(path.substring(start).toLowerCase(Locale.ROOT));
                if (material != null) {
                    matches.computeIfAbsent(path.substring(0, start), ignored -> new LinkedHashSet<>()).add(material);
                }
                int next = path.indexOf('/', start);
                if (next < 0) {
                    break;
                }
                start = next + 1;
            }
        }
        return matches;
    }

    private static List<String> strongestPrefixes(Map<String, Set<Material>> matches) {
        Comparator<Set<Material>> score = Comparator
                .comparingLong((Set<Material> values) -> values.stream().filter(Material::required).count())
                .thenComparingInt(Set::size);
        Set<Material> best = matches.values().stream().max(score).orElse(Set.of());
        return matches.entrySet().stream().filter(entry -> score.compare(entry.getValue(), best) == 0)
                .map(Map.Entry::getKey).sorted().toList();
    }

    private static String fallbackPrefix(Path archive, String declared, List<String> files) {
        if (!declared.isEmpty() && files.stream().anyMatch(path -> path.startsWith(declared))) {
            return declared;
        }
        String fileName = archive.getFileName().toString();
        String named = fileName.toLowerCase(Locale.ROOT).endsWith(".zip")
                ? fileName.substring(0, fileName.length() - 4) + "/"
                : "";
        return !named.isEmpty() && files.stream().anyMatch(path -> path.startsWith(named)) ? named : "";
    }

    private static Repair layoutRepair(String source, String target, Set<String> entries,
                                       List<String> files, String embeddedEntry) {
        if (!otherFiles(source, files, embeddedEntry).isEmpty()
                || source.isEmpty() && files.stream().anyMatch(path -> path.startsWith(target))) {
            return null;
        }

        Map<String, String> moves = new LinkedHashMap<>();
        Set<String> removals = new LinkedHashSet<>();
        for (String path : entries) {
            if (path.startsWith(source) && !path.equals(source) && !path.equals(target)) {
                moves.put(path, target + path.substring(source.length()));
            } else if (path.endsWith("/") && source.startsWith(path) && !target.startsWith(path)) {
                removals.add(path);
            }
        }
        if (moves.isEmpty()) {
            return null;
        }
        Repair repair = new Repair(moves, removals);
        return canApply(entries, repair) ? repair : null;
    }

    private static List<String> otherFiles(String prefix, List<String> files, String embeddedEntry) {
        return files.stream().filter(path -> !path.startsWith(prefix) && !path.equals(embeddedEntry)
                && SubmissionInspector.cleanupGroup(path).isEmpty()).toList();
    }

    private static String outermostPrefix(String prefix) {
        int slash = prefix.indexOf('/');
        return slash < 0 ? "" : prefix.substring(0, slash + 1);
    }

    private static String label(String prefix) {
        return prefix.isEmpty() ? "ZIP 根目录" : prefix;
    }
}

