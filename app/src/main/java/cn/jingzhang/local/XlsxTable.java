package cn.jingzhang.local;

import android.util.Xml;

import org.xmlpull.v1.XmlPullParser;
import org.xmlpull.v1.XmlPullParserException;

import java.io.ByteArrayInputStream;
import java.io.ByteArrayOutputStream;
import java.io.IOException;
import java.util.ArrayList;
import java.util.List;
import java.util.zip.ZipEntry;
import java.util.zip.ZipException;
import java.util.zip.ZipInputStream;

/**
 * 仅在内存中读取表格第一张工作表和共享字符串，忽略所有公式与外链。
 */
final class XlsxTable {
    private static final int MAX_EXPANDED = 28 * 1024 * 1024;
    private static final int MAX_PARTS = 120;
    private static final int MAX_STRINGS = BillFile.MAX_ROWS * 10;
    private static final String TAG_TEXT = "t";
    private static final String TAG_ITEM = "si";
    private static final String TAG_ROW = "row";
    private static final String TAG_CELL = "c";
    private static final String TAG_FORMULA = "f";
    private static final String TAG_VALUE = "v";
    private static final String SHARED = "s";

    private XlsxTable() {}

    static List<List<String>> read(byte[] data) throws IOException {
        byte[] sheet = null;
        byte[] strings = null;
        int total = 0;
        int parts = 0;
        try (ZipInputStream zip = new ZipInputStream(new ByteArrayInputStream(data))) {
            ZipEntry part;
            while ((part = zip.getNextEntry()) != null) {
                if (++parts > MAX_PARTS) {
                    throw new BillFile.InvalidFile("表格内容过多，请缩短时间范围");
                }
                boolean table = part.getName().equals("xl/worksheets/sheet1.xml");
                boolean shared = part.getName().equals("xl/sharedStrings.xml");
                ByteArrayOutputStream bytes = new ByteArrayOutputStream();
                byte[] buffer = new byte[8192];
                int size;
                while ((size = zip.read(buffer)) != -1) {
                    total += size;
                    if (total > MAX_EXPANDED) {
                        throw new BillFile.InvalidFile("表格解压后过大，请按月导出");
                    }
                    if (table || shared) {
                        bytes.write(buffer, 0, size);
                    }
                }
                if (table) {
                    sheet = bytes.toByteArray();
                } else if (shared) {
                    strings = bytes.toByteArray();
                }
            }
        } catch (ZipException invalid) {
            throw new BillFile.InvalidFile("请先解压邮件附件，再选择里面的 CSV 或 XLSX 文件");
        }
        if (sheet == null) {
            throw new BillFile.InvalidFile("未找到工作表。请先解压邮件里的 ZIP，再选择内部文件");
        }
        try {
            return rows(parser(sheet), strings == null ? new ArrayList<>() : sharedStrings(parser(strings)));
        } catch (XmlPullParserException | NumberFormatException error) {
            throw new BillFile.InvalidFile("工作表已损坏或格式不受支持");
        }
    }

    private static XmlPullParser parser(byte[] content) throws XmlPullParserException {
        XmlPullParser xml = Xml.newPullParser();
        xml.setFeature(XmlPullParser.FEATURE_PROCESS_DOCDECL, false);
        xml.setInput(new ByteArrayInputStream(content), null);
        return xml;
    }

    private static List<String> sharedStrings(XmlPullParser xml) throws IOException, XmlPullParserException {
        List<String> strings = new ArrayList<>();
        StringBuilder text = new StringBuilder();
        int token;
        while ((token = xml.next()) != XmlPullParser.END_DOCUMENT) {
            if (token == XmlPullParser.START_TAG && TAG_TEXT.equals(xml.getName())) {
                text.append(xml.nextText());
                checkText(text.length());
            } else if (token == XmlPullParser.END_TAG && TAG_ITEM.equals(xml.getName())) {
                strings.add(text.toString());
                text.setLength(0);
                if (strings.size() > MAX_STRINGS) {
                    throw new BillFile.InvalidFile("表格字段过多");
                }
            }
        }
        return strings;
    }

    private static List<List<String>> rows(XmlPullParser xml, List<String> strings)
        throws IOException, XmlPullParserException {
        List<List<String>> rows = new ArrayList<>();
        List<String> cells = new ArrayList<>();
        String type = null;
        int index = 0;
        int token;
        boolean formula = false;
        StringBuilder value = new StringBuilder();
        while ((token = xml.next()) != XmlPullParser.END_DOCUMENT) {
            String name = xml.getName();
            if (token == XmlPullParser.START_TAG) {
                if (TAG_ROW.equals(name)) {
                    cells = new ArrayList<>();
                } else if (TAG_CELL.equals(name)) {
                    type = xml.getAttributeValue(null, "t");
                    index = column(xml.getAttributeValue(null, "r"), cells.size());
                    value.setLength(0);
                    formula = false;
                } else if (TAG_FORMULA.equals(name)) {
                    formula = true;
                } else if (TAG_VALUE.equals(name) || TAG_TEXT.equals(name)) {
                    value.append(xml.nextText());
                    checkText(value.length());
                }
            } else if (token == XmlPullParser.END_TAG && TAG_CELL.equals(name)) {
                while (cells.size() <= index) {
                    cells.add("");
                }
                String string = formula ? "" : value.toString();
                if (SHARED.equals(type) && !string.isEmpty()) {
                    int key = Integer.parseInt(string);
                    if (key < 0 || key >= strings.size()) {
                        throw new BillFile.InvalidFile("表格中的共享字段不完整");
                    }
                    string = strings.get(key);
                }
                cells.set(index, string);
            } else if (token == XmlPullParser.END_TAG && TAG_ROW.equals(name)) {
                rows.add(cells);
                if (rows.size() > BillFile.MAX_ROWS) {
                    throw new BillFile.InvalidFile("账单行数过多，请按月导出");
                }
            }
        }
        return rows;
    }

    private static int column(String ref, int fallback) throws BillFile.InvalidFile {
        int value = 0;
        if (ref != null) {
            for (int i = 0; i < ref.length(); i++) {
                char letter = ref.charAt(i);
                if (letter < 'A' || letter > 'Z') {
                    break;
                }
                value = value * 26 + letter - 'A' + 1;
                if (value > BillFile.MAX_COLUMNS) {
                    throw new BillFile.InvalidFile("列数超出个人账单范围");
                }
            }
        }
        int result = value == 0 ? fallback : value - 1;
        if (result >= BillFile.MAX_COLUMNS) {
            throw new BillFile.InvalidFile("列数超出个人账单范围");
        }
        return result;
    }

    private static void checkText(int length) throws BillFile.InvalidFile {
        if (length > BillFile.MAX_FIELD) {
            throw new BillFile.InvalidFile("字段过长，请使用原始账单文件");
        }
    }
}
