package seek7.service;

import java.util.ArrayDeque;
import java.util.ArrayList;
import java.util.Collection;
import java.util.Comparator;
import java.util.HashMap;
import java.util.HashSet;
import java.util.LinkedHashMap;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.Objects;
import java.util.Set;
import java.util.regex.Matcher;
import java.util.regex.Pattern;

/** Content-derived, undirected document graph with cosine-ranked recommendations and BFS. */
public final class DocumentRelationshipGraph {
    public static final double MIN_SIMILARITY = 0.10;
    public static final int MIN_SHARED_KEYWORDS = 2;

    private static final Pattern WORD = Pattern.compile("[\\p{L}\\p{N}]+");
    private static final Set<String> STOP_WORDS = Set.of(
            "a", "about", "above", "after", "again", "against", "all", "am", "an", "and", "any", "are",
            "as", "at", "be", "because", "been", "before", "being", "below", "between", "both", "but",
            "by", "can", "could", "did", "do", "does", "doing", "down", "during", "each", "few", "for",
            "from", "further", "had", "has", "have", "having", "he", "her", "here", "hers", "herself",
            "him", "himself", "his", "how", "i", "if", "in", "into", "is", "it", "its", "itself", "just",
            "me", "more", "most", "my", "myself", "no", "nor", "not", "now", "of", "off", "on", "once",
            "only", "or", "other", "our", "ours", "ourselves", "out", "over", "own", "same", "she", "should",
            "so", "some", "such", "than", "that", "the", "their", "theirs", "them", "themselves", "then",
            "there", "these", "they", "this", "those", "through", "to", "too", "under", "until", "up", "very",
            "was", "we", "were", "what", "when", "where", "which", "while", "who", "whom", "why", "will",
            "with", "would", "you", "your", "yours", "yourself", "yourselves");

    private final Map<Integer, SearchEngineService.IndexedDocument> documents = new LinkedHashMap<>();
    private final Map<Integer, List<Edge>> adjacency = new LinkedHashMap<>();
    private int edgeCount;

    public DocumentRelationshipGraph(Collection<SearchEngineService.IndexedDocument> indexedDocuments) {
        Objects.requireNonNull(indexedDocuments, "indexedDocuments");
        List<SearchEngineService.IndexedDocument> ordered = indexedDocuments.stream()
                .sorted(Comparator.comparingInt(SearchEngineService.IndexedDocument::documentId))
                .toList();
        for (SearchEngineService.IndexedDocument document : ordered) {
            documents.put(document.documentId(), document);
            adjacency.put(document.documentId(), new ArrayList<>());
        }
        buildEdges(ordered);
    }

    public int nodeCount() {
        return documents.size();
    }

    public int edgeCount() {
        return edgeCount;
    }

    public List<Integer> neighborsOf(int documentId) {
        return adjacency.getOrDefault(documentId, List.of()).stream()
                .map(Edge::documentId)
                .toList();
    }

    public List<SearchEngineService.RelatedDocument> relatedDocuments(int documentId, int limit) {
        if (limit <= 0 || !documents.containsKey(documentId)) {
            return List.of();
        }
        return adjacency.get(documentId).stream()
                .limit(limit)
                .map(edge -> new SearchEngineService.RelatedDocument(
                        documents.get(edge.documentId()), edge.similarity(), edge.sharedKeywords()))
                .toList();
    }

    /** Returns the start document first, followed by its connected component in BFS order. */
    public List<SearchEngineService.TraversalDocument> breadthFirstTraversal(int startDocumentId) {
        SearchEngineService.IndexedDocument start = documents.get(startDocumentId);
        if (start == null) {
            return List.of();
        }

        List<SearchEngineService.TraversalDocument> traversal = new ArrayList<>();
        ArrayDeque<Integer> queue = new ArrayDeque<>();
        Set<Integer> visited = new HashSet<>();
        queue.addLast(startDocumentId);
        visited.add(startDocumentId);
        Map<Integer, Integer> distances = new HashMap<>();
        distances.put(startDocumentId, 0);

        while (!queue.isEmpty()) {
            int currentId = queue.removeFirst();
            int distance = distances.get(currentId);
            traversal.add(new SearchEngineService.TraversalDocument(
                    documents.get(currentId), distance, distance == 0));
            for (Edge edge : adjacency.get(currentId)) {
                if (visited.add(edge.documentId())) {
                    distances.put(edge.documentId(), distance + 1);
                    queue.addLast(edge.documentId());
                }
            }
        }
        return List.copyOf(traversal);
    }

    private void buildEdges(List<SearchEngineService.IndexedDocument> ordered) {
        List<Map<String, Integer>> frequenciesByDocument = new ArrayList<>(ordered.size());
        Map<String, Integer> documentFrequency = new HashMap<>();
        for (SearchEngineService.IndexedDocument document : ordered) {
            Map<String, Integer> frequencies = termFrequencies(document.content());
            frequenciesByDocument.add(frequencies);
            for (String term : frequencies.keySet()) {
                documentFrequency.merge(term, 1, Integer::sum);
            }
        }
        List<Map<String, Double>> vectors = frequenciesByDocument.stream()
                .map(frequencies -> toNormalizedVector(frequencies, ordered.size(), documentFrequency))
                .toList();

        for (int left = 0; left < ordered.size(); left++) {
            for (int right = left + 1; right < ordered.size(); right++) {
                Match match = compare(vectors.get(left), vectors.get(right));
                if (match.sharedContributions().size() < MIN_SHARED_KEYWORDS
                        || match.similarity() < MIN_SIMILARITY) {
                    continue;
                }
                List<String> sharedKeywords = match.sharedContributions().entrySet().stream()
                        .sorted(Map.Entry.<String, Double>comparingByValue().reversed()
                                .thenComparing(Map.Entry::getKey))
                        .map(Map.Entry::getKey)
                        .toList();
                int leftId = ordered.get(left).documentId();
                int rightId = ordered.get(right).documentId();
                adjacency.get(leftId).add(new Edge(rightId, match.similarity(), sharedKeywords));
                adjacency.get(rightId).add(new Edge(leftId, match.similarity(), sharedKeywords));
                edgeCount++;
            }
        }
        Comparator<Edge> recommendationOrder = Comparator.comparingDouble(Edge::similarity).reversed()
                .thenComparingInt(Edge::documentId);
        adjacency.values().forEach(edges -> edges.sort(recommendationOrder));
    }

    private static Map<String, Integer> termFrequencies(String text) {
        Map<String, Integer> frequencies = new HashMap<>();
        Matcher matcher = WORD.matcher(text.toLowerCase(Locale.ROOT));
        while (matcher.find()) {
            String term = matcher.group();
            if (term.length() >= 3 && !STOP_WORDS.contains(term)) {
                frequencies.merge(term, 1, Integer::sum);
            }
        }
        return frequencies;
    }

    private static Map<String, Double> toNormalizedVector(Map<String, Integer> frequencies,
                                                            int documentCount,
                                                            Map<String, Integer> documentFrequency) {
        Map<String, Double> vector = new HashMap<>();
        double squaredNorm = 0.0;
        for (Map.Entry<String, Integer> entry : frequencies.entrySet()) {
            int frequency = entry.getValue();
            double termFrequency = 1.0 + Math.log(frequency);
            double inverseDocumentFrequency = Math.log(
                    (1.0 + documentCount) / (1.0 + documentFrequency.get(entry.getKey()))) + 1.0;
            double weight = termFrequency * inverseDocumentFrequency;
            vector.put(entry.getKey(), weight);
            squaredNorm += weight * weight;
        }
        if (squaredNorm == 0.0) {
            return Map.of();
        }
        double norm = Math.sqrt(squaredNorm);
        vector.replaceAll((term, weight) -> weight / norm);
        return vector;
    }

    private static Match compare(Map<String, Double> left, Map<String, Double> right) {
        Map<String, Double> smaller = left.size() <= right.size() ? left : right;
        Map<String, Double> larger = smaller == left ? right : left;
        double similarity = 0.0;
        Map<String, Double> shared = new HashMap<>();
        for (Map.Entry<String, Double> term : smaller.entrySet()) {
            Double otherWeight = larger.get(term.getKey());
            if (otherWeight != null) {
                double contribution = term.getValue() * otherWeight;
                similarity += contribution;
                shared.put(term.getKey(), contribution);
            }
        }
        return new Match(similarity, shared);
    }

    private record Edge(int documentId, double similarity, List<String> sharedKeywords) {
        private Edge {
            sharedKeywords = List.copyOf(sharedKeywords);
        }
    }

    private record Match(double similarity, Map<String, Double> sharedContributions) {
    }
}
