import { createSocket, type Socket } from "node:dgram";

export const DISCOVERY_PORT = 7883;
export const DISCOVERY_QUESTION = "intercomm?";

/**
 * Lets phones find this server: a phone broadcasts the question on the Wi-Fi and the server answers
 * with its address. It gives away nothing else.
 */
export function startDiscovery(address: string, port = DISCOVERY_PORT): Socket {
  const answer = JSON.stringify({ app: "intercomm", address });
  const socket = createSocket("udp4");
  socket.on("message", (message, from) => {
    if (message.toString("utf8") === DISCOVERY_QUESTION) socket.send(answer, from.port, from.address);
  });
  // Phones can still type the address, so this must never stop the server.
  socket.on("error", (err) => {
    console.error(`Phones can't find this server by themselves: ${err.message}`);
    socket.close();
  });
  return socket.bind(port);
}
