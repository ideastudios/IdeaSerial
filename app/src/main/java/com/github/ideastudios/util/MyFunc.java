package com.github.ideastudios.util;

/**
 * @author benjaminwan
 * 数据转换工具
 */
public class MyFunc {
    //-------------------------------------------------------
    // 判断奇数或偶数，位运算，最后一位是1则为奇数，为0是偶数
    static public int isOdd(int num) {
        return num & 0x1;
    }

    //-------------------------------------------------------
    static public int HexToInt(String inHex)//Hex字符串转int
    {
        return Integer.parseInt(inHex, 16);
    }

    //-------------------------------------------------------
    static public byte HexToByte(String inHex)//Hex字符串转byte
    {
        return (byte) Integer.parseInt(inHex, 16);
    }

    //-------------------------------------------------------
    static public String Byte2Hex(Byte inByte)//1字节转2个Hex字符
    {
        return String.format("%02x", inByte).toUpperCase();
    }

    //-------------------------------------------------------
    static public String ByteArrToHex(byte[] inBytArr)//字节数组转转hex字符串
    {
        StringBuilder strBuilder = new StringBuilder();
        int j = inBytArr.length;
        for (int i = 0; i < j; i++) {
            strBuilder.append(Byte2Hex(inBytArr[i]));
            strBuilder.append(" ");
        }
        return strBuilder.toString();
    }

    //-------------------------------------------------------
    static public String ByteArrToHex(byte[] inBytArr, int offset, int byteCount)//字节数组转hex字符串，可选起始偏移与长度
    {
        if (inBytArr == null || offset < 0 || byteCount <= 0 || offset >= inBytArr.length) {
            return "";
        }
        StringBuilder strBuilder = new StringBuilder();
        int end = (int) Math.min((long) offset + byteCount, inBytArr.length);
        for (int i = offset; i < end; i++) {
            strBuilder.append(Byte2Hex(inBytArr[i]));
        }
        return strBuilder.toString();
    }

    //-------------------------------------------------------
    /** 校验字符串是否为合法 Hex（允许任意空白分隔符；空串视为合法） */
    static public boolean isValidHex(String inHex) {
        if (inHex == null) {
            return true;
        }
        for (int i = 0; i < inHex.length(); i++) {
            char c = inHex.charAt(i);
            if (Character.isWhitespace(c)) {
                continue;
            }
            boolean isHexDigit = (c >= '0' && c <= '9')
                    || (c >= 'a' && c <= 'f')
                    || (c >= 'A' && c <= 'F');
            if (!isHexDigit) {
                return false;
            }
        }
        return true;
    }

    //-------------------------------------------------------
    //转hex字符串转字节数组（自动去除所有空白符，兼容 "FF 00 11" 与 "FF0011"；非法字符返回空数组不崩溃）
    static public byte[] HexToByteArr(String inHex)//hex字符串转字节数组
    {
        if (inHex == null) {
            return new byte[0];
        }
        inHex = inHex.replaceAll("\\s+", "");
        if (inHex.isEmpty() || !isValidHex(inHex)) {
            return new byte[0];
        }
        int hexlen = inHex.length();
        byte[] result;
        if (isOdd(hexlen) == 1) {//奇数
            hexlen++;
            result = new byte[(hexlen / 2)];
            inHex = "0" + inHex;
        } else {//偶数
            result = new byte[(hexlen / 2)];
        }
        int j = 0;
        for (int i = 0; i < hexlen; i += 2) {
            result[j] = HexToByte(inHex.substring(i, i + 2));
            j++;
        }
        return result;
    }
}