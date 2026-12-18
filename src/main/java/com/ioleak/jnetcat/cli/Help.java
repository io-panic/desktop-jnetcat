package com.ioleak.jnetcat.cli;

public final class Help {

  private Help() {
  }

  public static String usage(String version) {
    return """
        JNetcat %s - network debugging tool (TCP/UDP client and server), Ncat compatible

        Usage:
          jnc [options] [host] [port]     connect as a client (-z: port scan, ranges and lists allowed)
          jnc -l [options] <port>         listen as a server

        Options (netcat / Ncat compatible):
          -4, --ipv4                  IPv4 addresses only
          -6, --ipv6                  IPv6 addresses only
          -l, --listen                bind and listen for incoming connections
          -k, --keep-open             listen mode: accept multiple connections concurrently (default: one)
          -m, --max-conns <n>         listen mode: maximum simultaneous connections (requires -k, default 100)
          -u, --udp                   use UDP instead of TCP
          -p, --source-port <port>    source port to use (listen port when -l is used)
          -s, --source <addr>         source address to use (does not affect -l)
          -w, --wait <time>           connect timeout (default 10s, 0 = no timeout)
          -i, --idle-timeout <time>   idle read/write timeout (0 = none)
          -d, --delay <time>          wait between read/writes
          -I, --receive-buffer <n>    TCP receive buffer size in bytes
          -O, --send-buffer <n>       TCP send buffer size in bytes
          -b                          UDP: enable broadcast
          -q <time>                   after EOF on stdin, wait <time> then quit
          -N                          accepted for compatibility (shutdown on EOF is the default)
              --no-shutdown           do not close the sending side on EOF of stdin
              --recv-only             only receive data, never send anything
              --send-only             only send data, ignore replies, quit on EOF
          -n, --nodns                 do not resolve hostnames via DNS
          -C, --crlf                  use CRLF for end-of-line sequence
          -e, --exec <command>        run a program connected to the socket
          -c, --sh-exec <command>     run a shell command connected to the socket
          -o, --output <file>         dump session data (in and out) to a file
          -x, --hex-dump <file>       dump session data (in and out) as hex to a file
              --append-output         append to -o/-x files instead of truncating them
              --allow <list>          listen mode: comma separated allowed hosts/CIDR (* for all)
              --allowfile <file>      listen mode: read allowed hosts from a file (one per line)
              --deny <list>           listen mode: comma separated denied hosts/CIDR
              --denyfile <file>       listen mode: read denied hosts from a file (one per line)
          -z                          zero-I/O mode: report open ports only
          -v, --verbose               increase log verbosity (may be repeated)
          -h, --help                  show this help
              --version               show the version

        JNetcat extensions:
              --jn-format <format>    stdout format: raw | hex | silent (default: raw)
              --jn-handler <kind>     listen handler: basic | echo | quote | shell (default: basic)
              --jn-quotes <file>      quotes file for the quote server (default: conf/quotes.txt)
              --jn-bind <address>     address to bind to in listen mode (default: all interfaces)
          -f, --jn-profile <file>     load defaults from a JSON profile

        Listen mode reads stdin and sends its lines to connected clients (all of them with -k);
        EOF on stdin half-closes the clients unless --no-shutdown.

        Time values are in seconds; append ms, s, m or h (e.g. 500ms, 2m).
        Options may be grouped (-zv) and values attached (-w5, -p8080, --wait=5).
        Precedence: built-in defaults < profile file < command line.

        Not supported: -t/--telnet, -U/--unixsock, --sctp, --ssl*, --proxy*,
        source routing (-g/-G), -M (TTL), -T (TOS).
        Note: -m is --max-conns as in Ncat (not the OpenBSD minttl option).

        Exit codes: 0 success, 1 error (network, usage or configuration).
        """.formatted(version);
  }
}
