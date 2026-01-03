package com.example.sso_auth_server

import org.springframework.boot.autoconfigure.SpringBootApplication
import org.springframework.boot.runApplication

@SpringBootApplication
class SsoAuthServerApplication

fun main(args: Array<String>) {
	runApplication<SsoAuthServerApplication>(*args)
}
