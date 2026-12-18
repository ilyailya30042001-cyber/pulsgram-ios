package main

import (
	"fmt"
	"os"
	"strings"

	"github.com/xtls/xray-core/core"
	_ "github.com/xtls/xray-core/main/distro/all"
	coreserial "github.com/xtls/xray-core/infra/conf/serial"
)

func main() {
	bad := 0
	for _, f := range os.Args[1:] {
		b, _ := os.ReadFile(f)
		cfg, err := coreserial.LoadJSONConfig(strings.NewReader(string(b)))
		if err != nil {
			fmt.Println(f, "CONFIG ERROR:", err)
			bad++
			continue
		}
		inst, err := core.New(cfg)
		if err != nil {
			fmt.Println(f, "CORE ERROR:", err)
			bad++
			continue
		}
		inst.Close()
		fmt.Println(f, "ok")
	}
	os.Exit(bad)
}
