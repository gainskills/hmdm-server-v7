package com.hmdm.util;

import java.io.*;
import java.util.Base64;

public class SerializationUtil {
    public static String serializeToString(Serializable obj) throws IOException {
        if (obj == null) {
            return null;
        }

        try (ByteArrayOutputStream baos = new ByteArrayOutputStream();
             ObjectOutputStream oos = new ObjectOutputStream(baos)) {

            oos.writeObject(obj);
            oos.flush();
            byte[] bytes = baos.toByteArray();

            return Base64.getEncoder().encodeToString(bytes);
        }
    }

    private static final ObjectInputFilter SESSION_DESERIALIZATION_FILTER = ObjectInputFilter.Config.createFilter(
            "maxdepth=10;maxrefs=20000;maxarray=10000;" +
            "com.hmdm.persistence.domain.*;com.hmdm.rest.json.*;com.hmdm.plugins.**;java.lang.*;java.util.*;!*"
    );

    @SuppressWarnings("unchecked")
    public static <T> T deserializeFromString(String data, Class<T> type)
            throws IOException, ClassNotFoundException {

        if (data == null) {
            return null;
        }

        byte[] bytes = Base64.getDecoder().decode(data);

        try (ByteArrayInputStream bais = new ByteArrayInputStream(bytes);
             ObjectInputStream ois = new ObjectInputStream(bais)) {
            ois.setObjectInputFilter(SESSION_DESERIALIZATION_FILTER);

            Object obj = ois.readObject();
            return type.cast(obj);
        }
    }
}
