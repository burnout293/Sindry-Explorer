package io.github.burnout293.explorer.cloud

import io.github.burnout293.explorer.data.Config
import io.github.burnout293.explorer.system.Safe

/** What a service calls Explorer, ready to use. */
class Pass(val id: String, val secret: String)

/**
 * The names under which Explorer itself is registered, so that signing in takes one touch. Empty until it is
 * registered: the user then gives a name of their own. None of them opens an account by itself.
 */
val BuiltIn: Map<Service, Pass> = emptyMap()

/** The one the user typed goes first. */
fun Config.pass(service: Service): Pass? = keys[service]?.let { Pass(it.id, Safe.unlock(it.secret)) } ?: BuiltIn[service]
