package com.plantaoalerta.shizuku;

interface IShellUserService {
    // Código oficial de transação de destruição do Shizuku UserService
    void destroy() = 16777114;

    // Executa comando shell com timeout curto em ms e retorna saída combinada (stdout + stderr)
    String exec(String command, long timeoutMillis) = 1;

    // Executa comando shell com timeout curto em ms e retorna exitCode (0 = sucesso, -1 = timeout/erro)
    int execExitCode(String command, long timeoutMillis) = 2;
}
