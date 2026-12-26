package dev.wayleave.domain;

import java.util.Optional;

/**
 * Something that has to be read to answer questions about a relation or permission.
 *
 * @param from what is asked about
 * @param relation the relation of the same object whose relationships are followed
 * @param target what is asked about the objects that they name, or empty if they are followed to the sets they name
 */
public record Step(Place from, String relation, Optional<String> target) {}
