package com.logistica.avaliacao.web;

import com.logistica.avaliacao.domain.ColetaId;
import com.logistica.avaliacao.service.AvaliacaoService;
import com.logistica.avaliacao.web.dto.AvaliacaoResponse;
import com.logistica.avaliacao.web.dto.RegistrarAvaliacaoRequest;
import io.swagger.v3.oas.annotations.Operation;
import io.swagger.v3.oas.annotations.tags.Tag;
import jakarta.validation.Valid;
import org.springframework.http.HttpStatus;
import org.springframework.web.bind.annotation.*;
import reactor.core.publisher.Mono;

@Tag(name = "Avaliações " , description = "Notas de qualidade e agiilidade (1 a 5) por coleta - origem MANUAL")
@RestController
@RequestMapping("/api/v1/avaliacoes")
public class AvaliacaoController {

    private final AvaliacaoService avaliacaoService;

    public AvaliacaoController(AvaliacaoService avaliacaoService) {
        this.avaliacaoService = avaliacaoService;
    }

    @Operation(summary = "Registra uma avaliação manual para uma coleta",
            description = "Só aceita coletas já conhecidas (409 COLETA_DESCONHECIDA caso contrário) e recusa "
                    + "uma segunda avaliação para a mesma coleta (409 AVALIACAO_DUPLICADA — UNIQUE no banco).")

    @PostMapping
    @ResponseStatus(HttpStatus.CREATED)
    public Mono<AvaliacaoResponse> registrar(@Valid @RequestBody RegistrarAvaliacaoRequest request) {
        return avaliacaoService.registrar(new ColetaId(request.coletaId()), request.notaQualidade(), request.notaAgilidade())
                .map(AvaliacaoResponse::de);
    }
}
