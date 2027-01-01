package ec.coop.pjl.credito

import static org.junit.jupiter.api.Assertions.assertEquals
import static org.junit.jupiter.api.Assertions.assertFalse
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get

import ch.qos.logback.classic.Logger
import ch.qos.logback.classic.spi.ILoggingEvent
import ch.qos.logback.core.read.ListAppender
import ec.coop.pjl.credito.config.ManejoErrores
import groovy.json.JsonSlurper
import org.junit.jupiter.api.AfterEach
import org.junit.jupiter.api.BeforeEach
import org.junit.jupiter.api.Test
import org.slf4j.LoggerFactory
import org.springframework.dao.DataIntegrityViolationException
import org.springframework.dao.DuplicateKeyException
import org.springframework.jdbc.UncategorizedSQLException
import org.springframework.test.web.servlet.MockMvc
import org.springframework.test.web.servlet.setup.MockMvcBuilders
import org.springframework.web.bind.annotation.GetMapping
import org.springframework.web.bind.annotation.PathVariable
import org.springframework.web.bind.annotation.RequestParam
import org.springframework.web.bind.annotation.RestController
import org.springframework.web.multipart.MaxUploadSizeExceededException
import org.springframework.web.multipart.MultipartException

import java.sql.SQLException
import java.time.LocalDate

/** Un dato mal formado es culpa de la petición: 400 o 422 con un texto propio, sin el valor ni el mensaje de Java o de Oracle. */
class DatosMalFormadosTest {

    static final String VALOR = 'valor-secreto-99'

    @RestController
    static class Controlador {
        static final Map<String, Closure> CASOS = [
                fecha     : { LocalDate.parse('2026-99-99') },
                texto     : { LocalDate.parse(VALOR) },
                numero    : { VALOR as Integer },
                argumento : { throw new IllegalArgumentException(VALOR) },
                tipo      : { VALOR as LocalDate },
                conversion: { Object o = VALOR; (Map) o },
                metodo    : { VALOR.noExiste() },
                propiedad : { VALOR.noExiste },
                multiparte: { throw new MultipartException(VALOR) },
                entero    : { sql(1438, '22003') },
                largo     : { throw new UncategorizedSQLException('insertar', "INSERT ${VALOR}", new SQLException("ORA-12899: ${VALOR}", '72000', 12899)) },
                fechaSql  : { throw new UncategorizedSQLException('insertar', "INSERT ${VALOR}", new SQLException("ORA-01843: ${VALOR}", '22008', 1843)) },
                repetido  : { throw new DuplicateKeyException(VALOR, new SQLException("ORA-00001: ${VALOR}", '23000', 1)) },
                grande    : { throw new MaxUploadSizeExceededException(10L) },
                caida     : { throw new UncategorizedSQLException('leer', "SELECT ${VALOR}", new SQLException("ORA-03113: ${VALOR}", '08000', 3113)) },
        ]

        private static sql(int codigo, String estado) {
            throw new DataIntegrityViolationException("INSERT ${VALOR}", new SQLException("ORA-0${codigo}: value ${VALOR}", estado, codigo))
        }

        @GetMapping('/caso/{nombre}')
        Map caso(@PathVariable('nombre') String nombre) { CASOS[nombre].call(); [:] }

        @GetMapping('/limite')
        Map limite(@RequestParam('limite') int limite) { [limite: limite] }
    }

    final MockMvc mvc = MockMvcBuilders.standaloneSetup(new Controlador()).setControllerAdvice(new ManejoErrores()).build()
    final ListAppender<ILoggingEvent> registro = new ListAppender<>()
    final Logger log = (Logger) LoggerFactory.getLogger(ManejoErrores)

    @BeforeEach
    void escuchar() { registro.start(); log.addAppender(registro) }

    @AfterEach
    void dejar() { log.detachAppender(registro) }

    private List pedir(String ruta) {
        def r = mvc.perform(get(ruta)).andReturn().response
        r.characterEncoding = 'UTF-8'
        [VALOR, 'java', 'groovy', 'ORA-', 'For input', 'could not be parsed'].each { assertFalse(r.contentAsString.contains(it), "${ruta}: ${r.contentAsString}") }
        [r.status, (new JsonSlurper().parseText(r.contentAsString) as Map).codigo]
    }

    @Test
    void cadaFormaDeDatoInvalidoResponde400() {
        ['fecha', 'texto', 'numero', 'argumento', 'tipo', 'conversion', 'metodo', 'propiedad', 'multiparte'].each { String caso ->
            assertEquals([400, 'DATO_NO_VALIDO'], pedir("/caso/${caso}"), caso)
        }
        assertEquals([400, 'DATO_NO_VALIDO'], pedir('/limite?limite=abc'))
        assertEquals([400, 'DATO_NO_VALIDO'], pedir('/limite'))
        assertEquals([413, 'CUERPO_DEMASIADO_GRANDE'], pedir('/caso/grande'))
    }

    @Test
    void loQueOracleNoAceptaResponde422YUnaBaseCaidaSigueSiendo503() {
        ['entero', 'largo', 'fechaSql'].each { assertEquals([422, 'DATO_NO_VALIDO'], pedir("/caso/${it}"), it) }
        assertEquals([409, 'ESTADO_INVALIDO'], pedir('/caso/repetido'))
        assertEquals([503, 'BASE_DE_DATOS'], pedir('/caso/caida'))
    }

    @Test
    void elRegistroDiceLaClaseDelErrorYNoElValor() {
        ['argumento', 'numero', 'entero', 'caida'].each { pedir("/caso/${it}") }
        assertEquals(4, registro.list.size())
        registro.list.each {
            assertFalse(it.formattedMessage.contains(VALOR), it.formattedMessage)
            assertEquals(null, it.throwableProxy)
        }
    }
}
