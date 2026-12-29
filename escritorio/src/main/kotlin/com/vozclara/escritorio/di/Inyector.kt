package com.vozclara.escritorio.di

import java.lang.reflect.Constructor
import java.lang.reflect.ParameterizedType
import java.lang.reflect.Type
import javax.inject.Inject
import javax.inject.Singleton

/**
 * Sustituto de Hilt en el PC: crea los objetos del código compartido con Android por reflexión, usando el mismo
 * constructor `@Inject` (o `@AssistedInject` para workers) que Hilt. Las clases `@Singleton` se crean una vez; el resto,
 * cada vez que se piden (igual que en Hilt). [enlazar] fija objetos ya creados (Context, base de datos, DAO…) y
 * [proveedor] los que se construyen a mano. `dagger.Lazy<T>` se resuelve al pedirlo.
 */
object Inyector {
    private val unicos = HashMap<Class<*>, Any>()
    private val proveedores = HashMap<Class<*>, () -> Any>()
    private val creando = HashSet<Class<*>>()

    fun <T : Any> enlazar(clase: Class<T>, valor: T) = synchronized(this) { unicos[clase] = valor }
    fun <T : Any> proveedor(clase: Class<T>, crear: () -> T) = synchronized(this) { proveedores[clase] = crear }
    inline fun <reified T : Any> enlazar(valor: T) = enlazar(T::class.java, valor)
    inline fun <reified T : Any> obtener(): T = obtener(T::class.java)

    /** Olvida todo (pruebas). */
    /** El único ya creado de [clase], sin crearlo si no existe. */
    fun <T : Any> siExiste(clase: Class<T>): T? = synchronized(this) { unicos[clase]?.let { clase.cast(it) } }
    fun reiniciar() = synchronized(this) { unicos.clear(); proveedores.clear(); creando.clear() }

    @Suppress("UNCHECKED_CAST")
    fun <T : Any> obtener(clase: Class<T>): T = synchronized(this) {
        unicos[clase]?.let { return it as T }
        proveedores[clase]?.let { p -> return (p() as T).also { if (unico(clase)) unicos[clase] = it } }
        // Una interfaz o clase base enlazada por un subtipo ya creado.
        unicos.entries.firstOrNull { clase.isAssignableFrom(it.key) }?.let { return it.value as T }
        val obj = crear(clase, emptyMap())
        if (unico(clase)) unicos[clase] = obj
        obj
    }

    private fun unico(c: Class<*>) = c.isAnnotationPresent(Singleton::class.java) || proveedores.containsKey(c)

    /**
     * Crea un objeto nuevo de [clase]; [extras]: valores por tipo para los parámetros asistidos (Context, WorkerParameters…).
     * Con el cerrojo del inyector (reentrante), como [obtener]: los workers se crean en otros hilos y [creando] es común.
     */
    fun <T : Any> crear(clase: Class<T>, extras: Map<Class<*>, Any>): T = synchronized(this) {
        @Suppress("UNCHECKED_CAST")
        val ctor = (clase.declaredConstructors.firstOrNull { it.isAnnotationPresent(Inject::class.java) || it.isAnnotationPresent(dagger.assisted.AssistedInject::class.java) }
            ?: clase.declaredConstructors.singleOrNull { it.parameterCount == 0 }
            ?: error("Sin constructor @Inject en ${clase.name}")) as Constructor<T>
        if (!creando.add(clase)) error("Dependencia circular en ${clase.name}")
        try {
            ctor.isAccessible = true
            val args = ctor.genericParameterTypes.map { resolver(it, extras) }.toTypedArray()
            ctor.newInstance(*args)
        } catch (e: java.lang.reflect.InvocationTargetException) {
            throw e.targetException
        } finally { creando.remove(clase) }
    }

    private fun resolver(tipo: Type, extras: Map<Class<*>, Any>): Any {
        if (tipo is ParameterizedType && tipo.rawType == dagger.Lazy::class.java) {
            val dentro = tipo.actualTypeArguments[0]
            val c = (if (dentro is ParameterizedType) dentro.rawType else dentro) as Class<*>
            return dagger.Lazy { obtener(c) }
        }
        val c = (if (tipo is ParameterizedType) tipo.rawType else tipo) as Class<*>
        extras.entries.firstOrNull { c.isAssignableFrom(it.key) }?.let { return it.value }
        return obtener(c)
    }
}
