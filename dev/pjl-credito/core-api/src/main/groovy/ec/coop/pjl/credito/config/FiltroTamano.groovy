package ec.coop.pjl.credito.config

import groovy.transform.CompileStatic
import jakarta.servlet.FilterChain
import jakarta.servlet.ReadListener
import jakarta.servlet.ServletInputStream
import jakarta.servlet.http.HttpServletRequest
import jakarta.servlet.http.HttpServletRequestWrapper
import jakarta.servlet.http.HttpServletResponse
import org.springframework.core.Ordered
import org.springframework.core.annotation.Order
import org.springframework.stereotype.Component
import org.springframework.web.filter.OncePerRequestFilter

import java.nio.charset.StandardCharsets
import java.util.regex.Pattern

/**
 * Tamaño máximo del cuerpo: 64 KB, antes de autenticar y de leer el JSON. Solo la carga de documentos admite más, con
 * el límite de spring.servlet.multipart, y los simuladores (/sim, solo en desarrollo), que reciben esos archivos. El
 * proxy aplica los mismos límites (nginx/); aquí valen también sin él.
 */
@CompileStatic
@Component
@Order(Ordered.HIGHEST_PRECEDENCE + 11)
class FiltroTamano extends OncePerRequestFilter {

    static final int MAXIMO = 64 * 1024
    private static final byte[] RESPUESTA = ('{"type":"about:blank","title":"Content Too Large","status":413,' +
            '"codigo":"CUERPO_DEMASIADO_GRANDE","detail":"La solicitud supera el tamaño máximo de 64 KB."}').getBytes(StandardCharsets.UTF_8)
    private static final Pattern DOCUMENTOS = ~'/api/v1/(movil/)?solicitudes/[0-9]+/documentos'

    @Override
    protected boolean shouldNotFilter(HttpServletRequest req) {
        String ruta = req.requestURI ?: ''
        ruta.startsWith('/sim/') || (req.method == 'POST' && DOCUMENTOS.matcher(ruta).matches())
    }

    @Override
    protected void doFilterInternal(HttpServletRequest req, HttpServletResponse res, FilterChain cadena) {
        if (req.contentLengthLong > MAXIMO) {
            rechazar(res)
        } else if (req.contentLengthLong >= 0) {
            cadena.doFilter(req, res)
        } else {
            // Sin Content-Length el tamaño solo se conoce al leer: se lee como mucho el límite y un byte más
            byte[] cuerpo = req.inputStream.readNBytes(MAXIMO + 1)
            if (cuerpo.length > MAXIMO) rechazar(res) else cadena.doFilter(new CuerpoLeido(req, cuerpo), res)
        }
    }

    private static void rechazar(HttpServletResponse res) {
        res.status = 413
        res.contentType = 'application/problem+json'
        res.outputStream.write(RESPUESTA)
    }

    private static final class CuerpoLeido extends HttpServletRequestWrapper {
        private final ByteArrayInputStream datos

        CuerpoLeido(HttpServletRequest req, byte[] cuerpo) {
            super(req)
            datos = new ByteArrayInputStream(cuerpo)
        }

        @Override
        ServletInputStream getInputStream() { new Entrada(datos) }

        @Override
        BufferedReader getReader() { new BufferedReader(new InputStreamReader(datos, StandardCharsets.UTF_8)) }
    }

    private static final class Entrada extends ServletInputStream {
        private final ByteArrayInputStream datos

        Entrada(ByteArrayInputStream datos) { this.datos = datos }

        @Override
        int read() { datos.read() }

        @Override
        int read(byte[] b, int desde, int largo) { datos.read(b, desde, largo) }

        @Override
        boolean isFinished() { datos.available() == 0 }

        @Override
        boolean isReady() { true }

        @Override
        void setReadListener(ReadListener oyente) { throw new UnsupportedOperationException('Lectura síncrona') }
    }
}
