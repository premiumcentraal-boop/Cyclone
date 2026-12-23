package com.cyclone.link;

import org.json.JSONException;
import org.json.JSONObject;

/** org.json with one kind of failure less: putting a word or a number in never fails. */
public final class LinkJson {
    private LinkJson() {}

    public static JSONObject of(Object... pairs) {
        JSONObject json = new JSONObject();
        for (int i = 0; i < pairs.length; i += 2) put(json, (String) pairs[i], pairs[i + 1]);
        return json;
    }

    public static void put(JSONObject json, String name, Object value) {
        try {
            json.put(name, value);
        } catch (JSONException e) {
            throw new IllegalStateException(e);
        }
    }

    /** Null if it is not one JSON object. */
    public static JSONObject read(String line) {
        try {
            return new JSONObject(line);
        } catch (JSONException e) {
            return null;
        }
    }
}
