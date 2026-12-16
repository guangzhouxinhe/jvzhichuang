package com.antshorttv.project;

import com.fasterxml.jackson.core.JsonProcessingException;
import com.fasterxml.jackson.databind.ObjectMapper;
import java.util.LinkedHashSet;
import java.util.Set;

/** The persisted inputs can precede creation of the corresponding AI video task. */
public record ContinuationMediaReferences(Set<String> paths, Set<Long> imageResultIds) {
    private static final ObjectMapper JSON = new ObjectMapper();

    public static ContinuationMediaReferences read(String snapshot) {
        try {
            var root = JSON.readTree(snapshot);
            if (root == null || !root.isObject()) throw new IllegalArgumentException("Invalid continuation snapshot");
            var paths = new LinkedHashSet<String>();
            var images = new LinkedHashSet<Long>();
            var request = root.path("request");
            paths.add(request.path("firstFrameUrl").asText(""));
            paths.add(request.path("lastFrameUrl").asText(""));
            for (var id : java.util.List.of(root.path("firstFrameImageId"), request.path("firstFrameImageId"), request.path("lastFrameImageId"))) {
                if (id.isIntegralNumber() && id.canConvertToLong() && id.asLong() > 0) images.add(id.asLong());
            }
            addPaths(root.path("snapshot"), paths);
            addPaths(root, paths);
            paths.remove("");
            return new ContinuationMediaReferences(paths, images);
        } catch (JsonProcessingException failure) {
            throw new IllegalArgumentException("Invalid continuation snapshot", failure);
        }
    }

    private static void addPaths(com.fasterxml.jackson.databind.JsonNode snapshot, Set<String> paths) {
        for (var reference : snapshot.path("references")) {
            paths.add(reference.path("objectStoragePath").asText(""));
            paths.add(reference.path("providerUrl").asText(""));
            paths.add(reference.path("browserDisplayUrl").asText(""));
        }
    }
}
