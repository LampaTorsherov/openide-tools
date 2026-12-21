// Disposable Linux core fixture for GoCoreChecks. Never run as a normal test.
package main

import "runtime"

func hold(ready chan bool, wait chan bool) {
	sample := []byte("Go D3 live memory")
	ready <- true
	<-wait
	runtime.KeepAlive(sample)
}

func main() {
	ready := make(chan bool)
	go hold(ready, make(chan bool))
	<-ready
	panic("D3 isolated fixture")
}
