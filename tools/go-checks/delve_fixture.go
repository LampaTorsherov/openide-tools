// A host-native test process, built only by CI. It has no debugger dependency.
package main

import (
	"fmt"
	"os"
	"strings"
)

func main() {
	if len(os.Args) != 2 || os.Args[1] != "version" {
		os.Exit(64)
	}
	switch os.Getenv("GO_DLV_FIXTURE_MODE") {
	case "valid":
		fmt.Println("Delve Debugger")
		fmt.Println("Version: 1.2.3")
	case "invalid":
		fmt.Println("wrong tool")
	case "broken":
		os.Exit(7)
	case "overflow":
		fmt.Print(strings.Repeat("x", 8193))
	default:
		os.Exit(65)
	}
}
