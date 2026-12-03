package br.com.ebc.core.util;
public class CpfUtil {
    public static boolean isValid(String cpf) {
        return cpf != null && cpf.length() == 11 && cpf.matches("\\d{11}");
    }
}
