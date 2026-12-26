package dev.wayleave.domain;

/** An object of an application, for example {@code document:roadmap}. */
public record ObjectRef(String type, String id) {

    public ObjectRef {
        Names.name(type, "object type");
        Names.id(id);
    }

    public static ObjectRef parse(String text) {
        int colon = text.indexOf(':');
        if (colon < 0) {
            throw new IllegalArgumentException("An object is written as type:id.");
        }
        return new ObjectRef(text.substring(0, colon), text.substring(colon + 1));
    }

    @Override
    public String toString() {
        return type + ":" + id;
    }
}
