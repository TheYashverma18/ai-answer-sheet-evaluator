package com.evaluator.model;

import java.util.List;

/**
 * Structured description of a drawn diagram.
 *
 * @param shapeType  e.g. "binary search tree", "flowchart", "labelled cell diagram"
 * @param nodes      node / box texts
 * @param edges      connections written as "A -> B"
 * @param labels     labels written on or next to the diagram
 */
public record DiagramInfo(String shapeType, List<String> nodes, List<String> edges, List<String> labels) {

    public DiagramInfo {
        nodes = nodes == null ? List.of() : List.copyOf(nodes);
        edges = edges == null ? List.of() : List.copyOf(edges);
        labels = labels == null ? List.of() : List.copyOf(labels);
    }
}
