package net.bombonato.olympus.common.backup;

import java.io.IOException;
import java.io.OutputStream;
import java.io.UncheckedIOException;
import java.time.Instant;
import java.util.List;
import java.util.Map;

import com.fasterxml.jackson.databind.ObjectMapper;
import com.fasterxml.jackson.databind.node.ArrayNode;
import com.fasterxml.jackson.databind.node.ObjectNode;

/**
 * Writes a service dump: newline-delimited JSON, one control object per header / table boundary and one JSON
 * array of text-or-null values per row.
 *
 * <pre>
 * {"type":"header","format":"olympus-service-dump","formatVersion":1,"service":"auth","schemaVersion":"3",...}
 * {"type":"table","name":"tenant","columns":["id","key",...]}
 * ["5f0c…","default",...]
 * {"type":"tableEnd","name":"tenant","rows":1}
 * {"type":"end","tables":6,"rows":42}
 * </pre>
 */
public final class DumpWriter {

    public static final String FORMAT = "olympus-service-dump";
    public static final int FORMAT_VERSION = 1;

    private final OutputStream out;
    private final ObjectMapper mapper;

    public DumpWriter(OutputStream out, ObjectMapper mapper) {
        this.out = out;
        this.mapper = mapper;
    }

    public void header(String service, String schemaVersion, Instant createdAt, Map<String, String> meta) {
        ObjectNode node = mapper.createObjectNode();
        node.put("type", "header");
        node.put("format", FORMAT);
        node.put("formatVersion", FORMAT_VERSION);
        node.put("service", service);
        node.put("schemaVersion", schemaVersion);
        node.put("createdAt", createdAt.toString());
        ObjectNode metaNode = node.putObject("meta");
        meta.forEach(metaNode::put);
        line(node);
    }

    public void beginTable(String name, List<String> columns) {
        ObjectNode node = mapper.createObjectNode();
        node.put("type", "table");
        node.put("name", name);
        ArrayNode cols = node.putArray("columns");
        columns.forEach(cols::add);
        line(node);
    }

    public void row(String[] values) {
        ArrayNode node = mapper.createArrayNode();
        for (String value : values) {
            node.add(value);
        }
        line(node);
    }

    public void endTable(String name, long rows) {
        ObjectNode node = mapper.createObjectNode();
        node.put("type", "tableEnd");
        node.put("name", name);
        node.put("rows", rows);
        line(node);
    }

    public void end(long tables, long rows) {
        ObjectNode node = mapper.createObjectNode();
        node.put("type", "end");
        node.put("tables", tables);
        node.put("rows", rows);
        line(node);
        try {
            out.flush();
        } catch (IOException ex) {
            throw new UncheckedIOException(ex);
        }
    }

    private void line(Object node) {
        try {
            out.write(mapper.writeValueAsBytes(node));
            out.write('\n');
        } catch (IOException ex) {
            throw new UncheckedIOException(ex);
        }
    }
}
