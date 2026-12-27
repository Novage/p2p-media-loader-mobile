// Who is at the other end of a connection to the local server
// (specs/local-server.md, "Who can use the ports").

#ifndef P2PML_PEER_H
#define P2PML_PEER_H

#include <stdbool.h>
#include <stdint.h>

// Whether this process has the client's end of the loopback connection from
// `client_port` to `server_port`: an IPv4 socket, or an IPv6 one with a mapped
// address, as Java makes. False for a socket of another process, for one that
// is closed already, and when the process's files cannot be listed. The caller
// checks that the client's address is 127.0.0.1: a client at another address can
// have the same port. Any thread.
bool p2pml_is_own_connection(uint16_t server_port, uint16_t client_port);

#endif
