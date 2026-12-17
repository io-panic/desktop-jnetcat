package com.ioleak.jnetcat.cli;

public final class Help {

  private Help() {
  }

  public static String usage(String version) {
    return """
        JNetcat %s - network debugging tool (TCP/UDP client and server)

        Usage:
          jnc [options] [host] [port]   connect as a client
          jnc -l [options] <port>       listen as a server

        Client positionals:
          host port   connect to host:port
          port        connect to 127.0.0.1:port

        Options:
          -l, --listen            run as a server (default: client)
          -u, --udp               use UDP (default: TCP)
          -k, --keep              server: keep listening after a connection ends
          -i, --interactive       client: read lines from stdin and send them
          -t, --timeout <ms>      client: connect and read idle timeout (0 = forever)
          -o, --output <format>   raw | hex | silent (default: raw)
              --host <address>    host to connect to (client) or bind to (server)
              --server <kind>     server handler: basic | echo | quote | exec
              --quotes <file>     quotes file for the quote server (UDP only)
          -f, --profile <file>    load defaults from a JSON profile
          -h, --help              show this help
          -V, --version           show the version

        Precedence: built-in defaults < profile file < command line.

        Exit codes: 0 success, 1 network error, 2 usage/config error.
        """.formatted(version);
  }
}
