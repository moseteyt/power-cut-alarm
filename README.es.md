# power-cut-alarm · Alarma de corte de luz

Una app Android que convierte un móvil viejo en una alarma de corte de luz: lo dejas enchufado y, cuando se va la corriente, hace sonar una sirena, manda un SMS a quien tú digas y apunta cuánto ha durado.

[English](README.md) · **Español**

| Mientras hay luz | Durante un corte |
|---|---|
| <img src="docs/mains-es.png" width="280" alt="Pantalla principal: hay luz, con el botón para dejar de vigilar y los ajustes de la alarma"> | <img src="docs/outage-es.png" width="280" alt="Corte de luz desde las 7:37, con un botón para parar el sonido y hasta cuándo aguanta la comida"> |

## Por qué

Hay gente que lo pide para vigilar un congelador, una tienda, una bomba de agua, un servidor o la casa de un familiar. En el hilo del foro de F-Droid sobre apps libres que faltan, alguien [pidió justo esto](https://forum.f-droid.org/t/what-types-of-apps-are-you-missing-from-the-foss-ecosystem/183/705) en 2024: una app que avise de la pérdida de corriente mientras carga «y quizá de la pérdida a la vez del wifi», para distinguir un corte de verdad de alguien que ha desenchufado el móvil.

## Alternativas

En Google Play hay apps cerradas que hacen una parte. Antes de elegir, mira dos que son libres:

- [Flockle Grid Outage Monitor](https://github.com/bennymamo/PowerOutageMonitor) (GPL) hace mucho más: avisos por Telegram y correo, control a distancia y copias cifradas. Elígela si tu router tiene batería propia y quieres avisos por Internet.
- [OWO Volt](https://github.com/StarScientist7/owo-volt) (GPL) también cronometra y apunta los cortes, además de avisar con voz de «batería llena» y tener modo antirrobo.

Esta es para quien quiere lo contrario: una sola pantalla, sin cuentas, sin permiso de Internet, con la comprobación del wifi para evitar falsas alarmas, y en español además de inglés. En diciembre de 2026, F-Droid no encuentra nada al buscar «power failure» o «power outage».

## Qué hace

- **Nota el corte** aunque la pantalla esté apagada, espera lo que tú digas (de 0 segundos a 10 minutos) para que un parpadeo no te despierte, y entonces hace sonar una sirena a todo volumen, esté como esté el tono del móvil.
- **Distingue un corte de un móvil desenchufado**, si quieres: con «Avisar solo si también se cae el wifi» se queda callada mientras el router siga vivo y avisa en cuanto se apaga.
- **Manda SMS a un máximo de 5 teléfonos** cuando se va la luz, cuando vuelve (con lo que ha durado) y cuando al propio móvil le queda poca batería. Reintenta los que fallan y dice en pantalla si el último salió de verdad. Como mucho 10 avisos en 24 horas, para que una luz que va y viene no dispare la factura. No admite números de emergencias ni números cortos.
- **Guarda una lista de los cortes** con inicio, duración, batería y si cayó el wifi, y la exporta como hoja de cálculo: útil para reclamar a la compañía eléctrica.
- **Dice hasta cuándo aguanta la comida** sin abrir las puertas: 4 horas en la nevera, 24 en un congelador a medias y 48 en uno lleno, según [la AESAN](https://www.aesan.gob.es/AECOSAN/web/noticias_y_actualizaciones/noticias/2025/alimentos_refrigerados.htm) y [la FDA](https://www.fda.gov/food/buy-store-serve-safe-food/food-and-water-safety-during-power-outages-and-floods) de Estados Unidos.
- **Sigue vigilando tras reiniciarse**, incluso antes de desbloquear el móvil.

## Instalación

1. Descarga el APK de la [última versión](https://github.com/moseteyt/power-cut-alarm/releases/latest) desde el móvil viejo y ábrelo. Android 8 o posterior.
2. Abre la app, pulsa **Empezar a vigilar** y arregla lo que salga en «Arregla esto antes».
3. Pulsa **Probarlo ahora** y después haz la prueba de verdad: desenchúfalo.

Si quieres SMS: desde Android 15 están bloqueados en las apps instaladas fuera de una tienda. Cuando pasa, la app explica cómo permitirlos: ajustes de la app → ⋮ → *Permitir ajustes restringidos* → Permisos → SMS.

## Límites

- **Si el móvil se apaga, se acaba la alarma.** Una batería vieja puede durar solo un par de horas; el último SMS sale al 15 %.
- **Los SMS necesitan una SIM con saldo y cobertura**, y en un apagón grande también pueden caer las antenas. No hay avisos por Internet.
- No distingue un diferencial que ha saltado, un cargador roto o un enchufe flojo de un corte en la calle: solo sabe que el cargador se ha quedado sin corriente y si cayó el wifi.
- Algunos fabricantes paran las apps en segundo plano diga lo que diga el usuario. Si ves huecos en la lista, busca tu modelo en [dontkillmyapp.com](https://dontkillmyapp.com).
- En Android 8 el sistema pide además el permiso de teléfono: por un fallo, esa versión se niega a mandar SMS sin él. La app no lo usa para nada más.
- Una SIM con PIN no puede mandar SMS tras un reinicio hasta que alguien lo escriba.
- Con «No molestar» en silencio total, Android también calla esta alarma.
- No es una alarma homologada. No le confíes equipos médicos ni nada de lo que dependa una vida.
- Un móvil siempre cargando debe estar sobre una superficie dura, a la vista y con su cargador original. Si tiene la batería hinchada, no lo uses.

## Privacidad

La app no tiene permiso de Internet, así que no puede enviar nada por la red. Los teléfonos, los ajustes y la lista de cortes se quedan en el móvil. Le pregunta a Android si hay wifi, pero nunca su nombre ni dónde estás.

## Desarrollo

Kotlin y las vistas propias de Android, sin librerías. Todas las decisiones están en [`Rules.kt`](app/src/main/java/io/github/moseteyt/powercutalarm/Rules.kt), que no sabe nada de Android.

```
./gradlew testDebugUnitTest lintDebug assembleDebug   # lógica, revisión y APK
./gradlew connectedDebugAndroidTest                   # en un emulador: le corta la corriente de verdad
```

GitHub pasa las dos cosas en cada cambio, en Android 8 y Android 15.

## Licencia

[MIT](LICENSE)
