package br.com.ebc.core.util;

public class CpfUtil {
    public static boolean isValid(String cpf) {
        if (cpf == null || cpf.length() != 11) return false;
        for (char c : cpf.toCharArray()) {
            if (!Character.isDigit(c)) return false;
        }
        return true;
    }
}
