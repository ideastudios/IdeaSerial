package com.github.ideastudios.util;

/**
 * Hex 与字节数组高性能转换工具。
 * 采用查表法与零正则单遍解析，避免高频收发时的装箱与临时字符串分配。
 *
 * @author benjaminwan, ideastudios
 */
public final class MyFunc {

    private static final char[] HEX_CHARS = "0123456789ABCDEF".toCharArray();

    private MyFunc() {
    }

    /** 判断奇数或偶数：最后一位是 1 则为奇数，为 0 是偶数 */
    public static int isOdd(int num) {
        return num & 0x1;
    }

    /** Hex 字符串转 int */
    public static int HexToInt(String inHex) {
        return Integer.parseInt(inHex, 16);
    }

    /** Hex 字符串转 byte */
    public static byte HexToByte(String inHex) {
        return (byte) Integer.parseInt(inHex, 16);
    }

    /** 1 字节转 2 个大写 Hex 字符（基本类型重载，避免自动装箱） */
    public static String Byte2Hex(byte inByte) {
        int v = inByte & 0xFF;
        return new String(new char[]{HEX_CHARS[v >>> 4], HEX_CHARS[v & 0x0F]});
    }

    /** 兼容旧签名的包装类型重载 */
    public static String Byte2Hex(Byte inByte) {
        return inByte == null ? "" : Byte2Hex(inByte.byteValue());
    }

    /** 字节数组转大写 Hex 字符串（每字节后跟一个空格，与历史输出格式保持一致） */
    public static String ByteArrToHex(byte[] inBytArr) {
        if (inBytArr == null || inBytArr.length == 0) {
            return "";
        }
        int len = inBytArr.length;
        char[] out = new char[len * 3];
        int pos = 0;
        for (byte b : inBytArr) {
            int v = b & 0xFF;
            out[pos++] = HEX_CHARS[v >>> 4];
            out[pos++] = HEX_CHARS[v & 0x0F];
            out[pos++] = ' ';
        }
        return new String(out);
    }

    /** 字节数组指定区间转紧凑大写 Hex 字符串（无空格分隔） */
    public static String ByteArrToHex(byte[] inBytArr, int offset, int byteCount) {
        if (inBytArr == null || offset < 0 || byteCount <= 0 || offset >= inBytArr.length) {
            return "";
        }
        int end = (int) Math.min((long) offset + byteCount, inBytArr.length);
        int count = end - offset;
        char[] out = new char[count * 2];
        int pos = 0;
        for (int i = offset; i < end; i++) {
            int v = inBytArr[i] & 0xFF;
            out[pos++] = HEX_CHARS[v >>> 4];
            out[pos++] = HEX_CHARS[v & 0x0F];
        }
        return new String(out);
    }

    /** 校验字符串是否为合法 Hex（允许任意空白分隔符；空串或 null 视为合法） */
    public static boolean isValidHex(String inHex) {
        if (inHex == null) {
            return true;
        }
        for (int i = 0, len = inHex.length(); i < len; i++) {
            char c = inHex.charAt(i);
            if (Character.isWhitespace(c)) {
                continue;
            }
            if (!isHexChar(c)) {
                return false;
            }
        }
        return true;
    }

    /**
     * Hex 字符串转字节数组：自动跳过空白符，兼容 "FF 00 11" 与 "FF0011"；
     * 奇数个有效 Hex 字符时高位补 0；含非法字符或为空时返回空数组不崩溃。
     */
    public static byte[] HexToByteArr(String inHex) {
        if (inHex == null || inHex.isEmpty()) {
            return new byte[0];
        }
        int len = inHex.length();
        int hexDigits = 0;
        for (int i = 0; i < len; i++) {
            char c = inHex.charAt(i);
            if (Character.isWhitespace(c)) {
                continue;
            }
            if (!isHexChar(c)) {
                return new byte[0];
            }
            hexDigits++;
        }
        if (hexDigits == 0) {
            return new byte[0];
        }

        byte[] result = new byte[(hexDigits + 1) >>> 1];
        int byteIndex = 0;
        boolean highNibble = (hexDigits & 1) == 0;
        int currentByte = 0;

        for (int i = 0; i < len; i++) {
            char c = inHex.charAt(i);
            if (Character.isWhitespace(c)) {
                continue;
            }
            int nibble = hexDigitValue(c);
            if (highNibble) {
                currentByte = nibble << 4;
                highNibble = false;
            } else {
                result[byteIndex++] = (byte) (currentByte | nibble);
                currentByte = 0;
                highNibble = true;
            }
        }
        return result;
    }

    private static boolean isHexChar(char c) {
        return (c >= '0' && c <= '9')
                || (c >= 'a' && c <= 'f')
                || (c >= 'A' && c <= 'F');
    }

    private static int hexDigitValue(char c) {
        if (c >= '0' && c <= '9') {
            return c - '0';
        }
        if (c >= 'a' && c <= 'f') {
            return c - 'a' + 10;
        }
        return c - 'A' + 10;
    }
}
