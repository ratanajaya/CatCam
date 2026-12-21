// Local TURN fixture. Only the test process and ADB reverse reach this listener.
package main

import (
	"bufio"
	"fmt"
	"net"
	"os"

	"github.com/pion/logging"
	"github.com/pion/turn/v4"
)

func main() {
	input := bufio.NewScanner(os.Stdin)
	if !input.Scan() || len(input.Text()) < 32 {
		panic("missing test secret")
	}
	listener, err := net.Listen("tcp4", "127.0.0.1:0")
	if err != nil {
		panic(err)
	}
	logs := logging.NewDefaultLoggerFactory()
	logs.DefaultLogLevel = logging.LogLevelDisabled
	server, err := turn.NewServer(turn.ServerConfig{
		Realm:         "catcam.test",
		LoggerFactory: logs,
		AuthHandler:   turn.LongTermTURNRESTAuthHandler(input.Text(), logs.NewLogger("turn")),
		ListenerConfigs: []turn.ListenerConfig{{
			Listener: listener,
			RelayAddressGenerator: &turn.RelayAddressGeneratorStatic{
				RelayAddress: net.ParseIP("127.0.0.1"), Address: "127.0.0.1",
			},
			PermissionHandler: func(_ net.Addr, peer net.IP) bool { return peer.IsLoopback() },
		}},
	})
	if err != nil {
		panic(err)
	}
	defer server.Close()
	fmt.Println(listener.Addr().(*net.TCPAddr).Port)
	input.Scan()
}
