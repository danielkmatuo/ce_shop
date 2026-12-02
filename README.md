# CE Shop

Loja pelo terminal feita em Java, RMI e ZooKeeper para o trabalho de Sistemas Distribuídos da UFABC.

## Executar

Precisa de JDK 17 ou superior e ZooKeeper 3.9.7. Defina `ZK_HOME`:

```bash
export ZK_HOME="/caminho/para/apache-zookeeper-bin"
```

Na raiz do projeto, execute cada comando em um terminal separado, começando pelo ZooKeeper:

```bash
bash zoo.sh
bash server.sh localhost:2181 1099 2
bash server.sh localhost:2181 1100 2
bash client.sh localhost:2181
```

Espere os dois servidores iniciarem antes de abrir o cliente. No Windows CMD, use `set "ZK_HOME=C:\caminho\para\apache-zookeeper-bin"` e os arquivos `.bat` no lugar de `bash ...sh`.

## Usar

No cliente: `LIST`, `ADD 001`, `CART`, `BUY` e `STATUS <orderId>`. Use `HELP` para ver os comandos e `EXIT` para sair.

Para repor estoque, abra `bash admin.sh localhost:2181` e use `RESTOCK 001 10`.

Reiniciar o script do ZooKeeper limpa os dados da loja.
